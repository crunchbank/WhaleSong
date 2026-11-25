/*
 * Copyright (c) 2026 Auxio Project
 * LockscreenBreach.kt is part of Auxio.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
 
package org.oxycblt.auxio.whale.lockscreen

import android.app.KeyguardManager
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import java.util.Calendar
import org.oxycblt.auxio.R
import timber.log.Timber as L

/**
 * A slow-motion humpback breach in place of the cover on the lock screen's media player.
 *
 * The player is drawn by Android; all WhaleSong gives it is a picture. Measured on a Pixel 9 Pro
 * (Android 17), the player shows a new picture only when the media notification is re-posted, keeps
 * up with 4 a second (more is throttled and dropped), fades each one in over about 0.2 s, and takes
 * its colours from it. So this sends 4 frames a second, all under one sky, while (and only while)
 * the screen is on, the lock screen is showing and music is playing. A calm sea rests between
 * breaches. Unlocking, the screen going off, pausing, a car display or turning the setting off puts
 * the real cover straight back. Everything else in the metadata stays the song's own.
 *
 * [apply] puts metadata into the media session and re-posts the notification.
 */
class LockscreenBreach(
    private val context: Context,
    private val apply: (MediaMetadataCompat) -> Unit,
) : SharedPreferences.OnSharedPreferenceChangeListener {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private val key = context.getString(R.string.ws_set_key_lockscreen_breach)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val uiMode = context.getSystemService(UiModeManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    private var scene: BreachScene? = null
    private val frames = arrayOfNulls<Bitmap>(3)
    private var next = 0
    /** The last frame fully drawn and on screen, for a song change mid-breach. Main thread. */
    private var lastShown: Bitmap? = null

    private var real: MediaMetadataCompat? = null
    private var playing = false
    private var attached = false
    private var running = false
    private var startedAt = 0L
    /** The frame on screen: -1 calm sea, else the breach's frame. */
    private var shown = Int.MIN_VALUE
    private var cycle = -1
    private var sky: BreachScene.Sky? = null

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update()
        }

    private val tick =
        object : Runnable {
            override fun run() {
                if (!running) return
                step()
                val now = SystemClock.uptimeMillis()
                main.postAtTime(this, now + FRAME_MS - (now - startedAt) % FRAME_MS)
            }
        }

    fun attach() {
        if (attached) return
        attached = true
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        prefs.registerOnSharedPreferenceChangeListener(this)
        update()
    }

    fun release() {
        if (!attached) return
        attached = false
        context.unregisterReceiver(receiver)
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        stop(restore = false)
        thread?.quitSafely()
        thread = null
        worker = null
    }

    /** The song's own metadata, with its real cover. Null when nothing is playing. */
    fun setMetadata(metadata: MediaMetadataCompat?) {
        real = metadata
        if (metadata == null) {
            stop(restore = false)
            lastShown = null
            return
        }
        // While the whale is up (even with the screen off), keep the picture and take the new
        // song's text at once; update() puts the cover back if the whale shouldn't be up.
        val last = lastShown
        apply(if (last != null) withArt(metadata, last) else metadata)
        update()
    }

    fun setPlaying(isPlaying: Boolean) {
        playing = isPlaying
        update()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, changed: String?) {
        if (changed == key) update()
    }

    /** Everything but the screen being on: the whale may stay up while the screen is off. */
    private fun allowed(): Boolean =
        attached &&
            playing &&
            real != null &&
            prefs.getBoolean(key, true) &&
            keyguard.isKeyguardLocked &&
            uiMode.currentModeType != Configuration.UI_MODE_TYPE_CAR

    private fun update() {
        val allowed = allowed()
        val want = allowed && power.isInteractive
        when {
            want && !running -> start()
            // Screen off: stop drawing, but leave the whale up rather than putting the cover back,
            // or the cover would flash on the lock screen each time the screen wakes.
            !want && running -> stop(restore = !allowed)
            // Unlocked, paused or switched off while the screen was off: now the cover goes back.
            !allowed && lastShown != null -> restore()
        }
    }

    private fun restore() {
        lastShown = null
        real?.let(apply)
    }

    private fun start() {
        L.d("Lock screen breach starting")
        if (thread == null) {
            thread = HandlerThread("WhaleSong lock screen breach").also { it.start() }
            worker = Handler(thread!!.looper)
        }
        running = true
        startedAt = SystemClock.uptimeMillis()
        shown = Int.MIN_VALUE
        cycle = -1
        main.removeCallbacks(tick)
        main.post(tick)
    }

    private fun stop(restore: Boolean) {
        if (!running) return
        L.d("Lock screen breach stopping")
        running = false
        main.removeCallbacks(tick)
        worker?.removeCallbacksAndMessages(null)
        if (restore) restore()
    }

    /** Works out which picture belongs on screen now, and sends it if it has changed. */
    private fun step() {
        val s = scene ?: BreachScene().also { scene = it }
        val breachS = (s.to - s.from) / SLOW
        val period = FIRST_CALM_S + breachS + CALM_S
        val elapsed = (SystemClock.uptimeMillis() - startedAt) / 1000f
        val n = (elapsed / period).toInt()
        val inCycle = elapsed - n * period
        if (n != cycle) {
            // A new breach: choose its sky by the clock, and keep it to the end.
            cycle = n
            sky = BreachScene.Sky.at(hourNow())
            shown = Int.MIN_VALUE
        }
        val b = inCycle - FIRST_CALM_S
        val frame = if (b < 0f || b >= breachS) -1 else (b * FPS).toInt()
        if (frame == shown) return
        shown = frame
        val t = if (frame < 0) 0f else s.from + frame / FPS * SLOW
        val skyNow = sky ?: return
        val bitmap =
            frames[next]
                ?: Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).also {
                    frames[next] = it
                }
        next = (next + 1) % frames.size
        worker?.post {
            s.draw(Canvas(bitmap), WIDTH, HEIGHT, t, skyNow)
            main.post {
                val m = real
                if (running && m != null) {
                    lastShown = bitmap
                    apply(withArt(m, bitmap))
                }
            }
        }
    }

    private fun withArt(m: MediaMetadataCompat, art: Bitmap) =
        MediaMetadataCompat.Builder(m)
            .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, art)
            .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art)
            .build()

    private fun hourNow(): Float {
        val c = Calendar.getInstance()
        return c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
    }

    private companion object {
        /** As fast as the lock screen keeps up with (measured). */
        const val FPS = 4f
        const val FRAME_MS = 250L
        /** Slow motion: the breach plays at this fraction of its speed in the progress line. */
        const val SLOW = 0.4f
        /** Calm sea before each breach (so the first comes soon after the lock screen shows)... */
        const val FIRST_CALM_S = 1.5f
        /** ...and after it: 6 s of calm between breaches in all. */
        const val CALM_S = 4.5f
        /** About twice the player card's size on a phone, in px. */
        const val WIDTH = 664
        const val HEIGHT = 308
    }
}
