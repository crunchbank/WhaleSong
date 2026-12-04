/*
 * Copyright (c) 2026 crunchbank (WhaleSong).
 *
 * This file is part of WhaleSong, a modified version of Auxio.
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
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.min
import org.oxycblt.auxio.R
import timber.log.Timber as L

/**
 * A whale or dolphins in place of the cover on the lock screen's media player: one still picture
 * per song from [LockscreenScene]'s library, moving on to the next with each new song, under a sky
 * for the time of day.
 *
 * The player is drawn by Android; all WhaleSong gives it is a picture. It shows a new one only when
 * the media notification is re-posted, fades each one in and takes its colours from it, so this
 * sends as few as it can: one when the song changes, and a fresh sky when the screen wakes or
 * sleeps if the time of day has moved on. An earlier animated breach cost about a whole CPU core
 * while the lock screen was lit, and flickered, so nothing here animates.
 *
 * The picture goes up when the screen goes off (so the cover never flashes on waking) and stays
 * while the lock screen shows; unlocking, a car display or turning the setting off puts the real
 * cover straight back. Everything else in the metadata stays the song's own.
 *
 * [apply] puts metadata into the media session and re-posts the notification.
 */
class LockscreenWhales(
    private val context: Context,
    private val apply: (MediaMetadataCompat) -> Unit,
) : SharedPreferences.OnSharedPreferenceChangeListener {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private val key = context.getString(R.string.ws_set_key_lockscreen_breach)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val uiMode = context.getSystemService(UiModeManager::class.java)
    private var scene: LockscreenScene? = null

    private var attached = false
    private var real: MediaMetadataCompat? = null
    private var song: String? = null
    /** Which picture this song gets. Kept across restarts, so the library keeps cycling. */
    private var index = prefs.getInt(INDEX_KEY, 0)

    /** The picture on the lock screen, or null while the real cover is showing. */
    private var shown: Bitmap? = null
    private var shownIndex = -1
    private var shownHour = 0f

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update()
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
        shown = null
        scene = null
    }

    /** The song's own metadata, with its real cover. Null when nothing is playing. */
    fun setMetadata(metadata: MediaMetadataCompat?) {
        real = metadata
        if (metadata == null) {
            shown = null
            song = null
            return
        }
        // A new song moves on to the next picture; the same song again (its cover loading, a
        // setting changing) keeps the one it has.
        val id = songOf(metadata)
        if (id != song) {
            song = id
            index = (index + 1) % LockscreenScene.COUNT
            prefs.edit { putInt(INDEX_KEY, index) }
        }
        if (wanted()) show(metadata)
        else {
            shown = null
            apply(metadata)
        }
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, changed: String?) {
        if (changed == key) update()
    }

    /** On the lock screen, or about to be: the screen is off, so it will lock. */
    private fun wanted(): Boolean =
        attached &&
            real != null &&
            prefs.getBoolean(key, true) &&
            uiMode.currentModeType != Configuration.UI_MODE_TYPE_CAR &&
            (keyguard.isKeyguardLocked || !power.isInteractive)

    private fun update() {
        val m = real ?: return
        when {
            wanted() -> if (shown == null || shownIndex != index || !skyFresh()) show(m)
            shown != null -> {
                L.d("Lock screen whale: cover back")
                shown = null
                apply(m)
            }
        }
    }

    private fun skyFresh(): Boolean {
        val d = abs(hourNow() - shownHour)
        return min(d, 24f - d) < SKY_STALE_H
    }

    /** Sends [m] with this song's picture, drawing it only if the one up is not it. */
    private fun show(m: MediaMetadataCompat) {
        val up = shown
        val picture =
            if (up != null && shownIndex == index && skyFresh()) up
            else {
                L.d("Lock screen whale: drawing picture $index")
                val hour = hourNow()
                val s = scene ?: LockscreenScene().also { scene = it }
                Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).also {
                    s.draw(Canvas(it), WIDTH, index, LockscreenScene.Sky.at(hour))
                    shownIndex = index
                    shownHour = hour
                }
            }
        shown = picture
        apply(
            MediaMetadataCompat.Builder(m)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, picture)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, picture)
                .build(),
        )
    }

    private fun songOf(m: MediaMetadataCompat) =
        listOf(
                MediaMetadataCompat.METADATA_KEY_TITLE,
                MediaMetadataCompat.METADATA_KEY_ARTIST,
                MediaMetadataCompat.METADATA_KEY_ALBUM,
            )
            .joinToString("\u0000") { m.getText(it)?.toString() ?: "" } +
            "\u0000" +
            m.getLong(MediaMetadataCompat.METADATA_KEY_DURATION) +
            "\u0000" +
            m.getLong(MediaMetadataCompat.METADATA_KEY_TRACK_NUMBER) +
            "\u0000" +
            m.getLong(MediaMetadataCompat.METADATA_KEY_DISC_NUMBER)

    private fun hourNow(): Float {
        val c = Calendar.getInstance()
        return c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
    }

    private companion object {
        /**
         * About twice the player card's size on a phone, in px: one picture a song, so be sharp.
         */
        const val WIDTH = 664
        val HEIGHT = (WIDTH / LockscreenScene.ASPECT).toInt()
        /** Redraw the sky once the clock has moved on this far, in hours. */
        const val SKY_STALE_H = 0.25f
        const val INDEX_KEY = "ws_lockscreen_whale_index"
    }
}
