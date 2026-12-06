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

package org.oxycblt.auxio.whale.sightings

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.slider.Slider
import com.google.android.material.slider.WavySlider
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Now and then, a humpback whale appears in the played part of the Now Playing seek bar, which
 * becomes the sea: its top edge is the water, and every disturbance sends real ripples along it.
 * Each sighting is one of four routines (see [Routine]), designed and tuned as mockups in art/:
 * - surfacing to blow, rest and sink away;
 * - a mother and calf cruising together;
 * - the deep dive, lifting the fluke (the app icon's) clear of the water;
 * - a breach, rolling onto its back in the air and crashing down.
 *
 * The first sighting of a song comes once a sixth of it has played, checked every second, then one
 * every 20 to 60 seconds. A new song starts the count over. Everything is drawn in the window's
 * overlay (the slider's own bounds are far too short for a breach), so no layout changes; the
 * progress thumb is left clear. Frames come from [Choreographer], not an animator, so it also runs
 * when the system animation scale is off. Between sightings nothing runs but one delayed callback.
 *
 * Sightings can also be summoned ([summon], the Now Playing easter-egg button): one starts at once,
 * paused or playing, or waits its turn behind the one already showing.
 */
class WhaleSightings(
    private val slider: Slider,
    /** True while a sighting may start: playing, past the first-sighting point, not seeking. */
    private val canStart: () -> Boolean,
    /** True while a running sighting may carry on; when it turns false the sighting fades out. */
    private val canContinue: () -> Boolean,
    /** Identifies the current song, so each song gets its own first sighting. */
    private val songKey: () -> Any?,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val drawable = SeaDrawable()
    private var routine: Routine? = null
    private var clock = 0f
    private var fadeFrom = -1f
    private var sightings = 0
    private var resumed = false
    private var lastSightingSong: Any? = NO_SONG
    private var nextSightingAt = 0L
    private var lastFrameNanos = 0L
    /** Summoned sightings still to come. */
    private var pending = 0
    /** Whether the running sighting was summoned, and on which song. */
    private var summoned = false
    private var summonedSong: Any? = null
    /** WhaleSong: when the summon button was last pressed, newest last; and a Kraken on its way. */
    private val presses = ArrayDeque<Long>()
    private var krakenDue = false

    /** What [summon] did. */
    enum class Summon {
        /** A sighting started now. */
        STARTED,
        /** One is already showing; another will follow it. */
        QUEUED,
        /** Too little of the song has played for a whale yet; one will come once there is room. */
        WAITING,
        /** WhaleSong: pressed too often too quickly. The Kraken comes instead. */
        KRAKEN,
        /** WhaleSong: the Kraken is coming or showing; the button does nothing until it has gone. */
        IGNORED,
    }

    /** Where on the bar this sighting is drawn: its sea's offset along the line, and its scale. */
    private var offsetDp = 0f
    private var scale = 1f
    /**
     * WhaleSong: whether this sighting runs the other way: the routine mirrored within its own
     * stretch of sea (so it never leaves the water), while the tide still comes in from the left.
     */
    private var mirrored = false

    /** A routine x, mirrored within the routine's sea when [mirrored]; its own inverse. */
    private fun flip(x: Float) = if (mirrored) Routine.LEFT + Routine.SEA_END - x else x

    private val frame =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val r = routine ?: return
                val dt =
                    if (lastFrameNanos == 0L) 0f
                    else min((frameTimeNanos - lastFrameNanos) / 1_000_000_000f, 0.05f)
                lastFrameNanos = frameTimeNanos
                clock += dt
                val carryOn = if (summoned) songKey() == summonedSong else canContinue()
                if (fadeFrom < 0f && (!carryOn || opacity() < 0.5f)) fadeFrom = clock
                if (clock >= endOf(r) || (fadeFrom >= 0f && clock - fadeFrom >= FADE)) {
                    stopSighting()
                    return
                }
                slider.rootView.invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

    private val scheduled = Runnable {
        if (!resumed || routine != null) return@Runnable
        if (pending > 0) {
            if (roomForSummoned()) {
                pending--
                startSighting(summon = true, kraken = krakenDue)
            } else {
                schedule()
            }
            return@Runnable
        }
        // A new song is always due its first sighting; within a song, wait out the gap.
        val due = songKey() != lastSightingSong || SystemClock.elapsedRealtime() >= nextSightingAt
        if (due && canStart() && opacity() > 0.99f && seaWidthDp() >= MIN_SEA_DP) {
            startSighting()
            if (routine != null) return@Runnable // stopSighting() schedules the next one
        }
        schedule()
    }

    fun resume() {
        if (resumed) return
        resumed = true
        schedule()
    }

    /**
     * Makes a sighting happen now, whether or not the song is playing, or queues one to follow the
     * sighting already showing.
     */
    fun summon(): Summon {
        // WhaleSong: too many presses too quickly summon the Kraken. Whatever is showing slips
        // away, the whales still queued are forgotten, and it comes next.
        if (krakenDue || routine is KrakenRoutine) return Summon.IGNORED
        val now = SystemClock.elapsedRealtime()
        presses.addLast(now)
        while (presses.size > KRAKEN_PRESSES) presses.removeFirst()
        if (presses.size == KRAKEN_PRESSES && now - presses.first() <= KRAKEN_WINDOW_MS) {
            presses.clear()
            krakenDue = true
            pending = 1
            if (routine != null) {
                dive()
            } else if (roomForSummoned()) {
                pending = 0
                startSighting(summon = true, kraken = true)
            } else {
                schedule()
            }
            return Summon.KRAKEN
        }
        if (routine != null) {
            pending++
            return Summon.QUEUED
        }
        if (roomForSummoned()) {
            startSighting(summon = true)
            return Summon.STARTED
        }
        pending++
        schedule()
        return Summon.WAITING
    }

    private fun roomForSummoned() = resumed && opacity() > 0.99f && seaWidthDp() >= MIN_SEA_DP

    /** Stops everything at once (screen left, or sightings turned off). */
    fun pause() {
        pending = 0
        krakenDue = false
        resumed = false
        handler.removeCallbacks(scheduled)
        stopSighting()
    }

    /** Ends a running sighting early, fading it out (seek, pause, song change). */
    fun dive() {
        if (routine != null && fadeFrom < 0f) fadeFrom = clock
    }

    /**
     * Checks once a second whether a sighting is due: a song's first comes as soon as a sixth of
     * it has played, later ones 20–60 seconds after the last ended. Checking often, rather than
     * sleeping through the gap, means a song change mid-gap still gets its first sighting on time.
     */
    private fun schedule(delay: Long = POLL_MS) {
        handler.removeCallbacks(scheduled)
        if (!resumed) return
        handler.postDelayed(scheduled, delay)
    }

    private fun startSighting(summon: Boolean = false, kraken: Boolean = false) {
        val host = slider.rootView as? ViewGroup ?: return
        sightings++
        summoned = summon
        summonedSong = songKey()
        lastSightingSong = songKey()
        // Each routine is designed in a sea of SEA_DP; a shorter played line scales it down to fit,
        // a longer one places it somewhere along the line.
        val sea = seaWidthDp()
        scale = min(1f, sea / SEA_DP)
        offsetDp = Random.nextFloat() * max(0f, sea - SEA_DP)
        // WhaleSong: past halfway through the song, a whale sometimes comes from the other side.
        val secondHalf = fraction() > 0.5f
        if (kraken) {
            // The Kraken comes up out of the unplayed line, so its sea ends at the thumb and it
            // never runs mirrored. It comes up as far past the thumb as it was designed to, or
            // nearer, where little of the song is left.
            krakenDue = false
            offsetDp = max(0f, sea - SEA_DP)
            val unit = density * scale
            val thumb = Routine.SEA_END + thumbClearance() / unit
            val lineEnd = thumb + slider.trackWidth * (1f - fraction()) / unit
            val home =
                min(thumb + KrakenRoutine.HOME_PAST_THUMB, lineEnd - KrakenRoutine.HOME_FROM_END)
                    .coerceAtLeast(thumb + KrakenRoutine.HOME_MIN_PAST_THUMB)
            routine = KrakenRoutine(home)
            mirrored = false
        } else {
            routine = pickRoutine(secondHalf)
            mirrored =
                debugProp("debug.whalesong.mirror")?.let { it == "1" }
                    ?: (secondHalf && Random.nextFloat() < MIRROR_CHANCE)
        }
        clock = 0f
        fadeFrom = -1f
        // WhaleSong: the incoming wave laps against the thumb end as it arrives, sending a small
        // ripple back along the line: in the routine's own units and clock.
        // (Where the routine is mirrored, so is its sea: the ripple still starts at the thumb.)
        routine?.sea?.add(IN_DUR * LAP_AT - LEAD, flip((sea - 3f - offsetDp) / scale + Routine.LEFT), LAP_DP / scale, 4f)
        drawable.setBounds(0, 0, host.width, host.height)
        host.overlay.add(drawable)
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frame)
    }

    /**
     * Surfacing and the deep dive are the common sightings, a mother and calf and a pod of leaping
     * dolphins less so, a breach rare (about one in eleven), and never the first of a session.
     * WhaleSong: in the second half of a song a breach is three times as likely (about one in
     * five).
     */
    private fun pickRoutine(secondHalf: Boolean): Routine {
        val forced = debugProp("debug.whalesong.routine")?.toIntOrNull()
        val breaches = if (secondHalf) 3 else 1
        val roll =
            when (forced) {
                0 -> 0
                1 -> 3
                2 -> 6
                3 -> 10
                4 -> 8
                else -> Random.nextInt(if (sightings > 1) 10 + breaches else 10)
            }
        return when {
            roll < 3 -> SurfaceRoutine()
            roll < 6 -> FlukeRoutine()
            roll < 8 -> CruiseRoutine()
            roll < 10 -> LeapRoutine()
            else -> BreachRoutine()
        }
    }

    private fun stopSighting() {
        val wasRunning = routine != null
        Choreographer.getInstance().removeFrameCallback(frame)
        routine = null
        (slider.rootView as? ViewGroup)?.let {
            it.overlay.remove(drawable)
            it.invalidate()
        }
        if (wasRunning) {
            val gap = debugProp("debug.whalesong.gap")?.toLongOrNull()?.times(1000)
            nextSightingAt = SystemClock.elapsedRealtime() + (gap ?: Random.nextLong(MIN_GAP_MS, MAX_GAP_MS + 1))
            // A queued, summoned whale follows straight on; otherwise back to waiting.
            schedule(if (pending > 0) QUEUE_DELAY_MS else POLL_MS)
        }
    }

    // --- The tide: the sea rolls in as a little wave, and ebbs away at the end ---------------------
    // Designed in art/sighting-tide-mockup.html. The sighting's clock starts as the wave sets off
    // from the line's left end; the routine starts LEAD seconds later, and the water starts to ebb
    // EBB_OVERLAP seconds before the routine ends, while its last ripples settle.

    /** The routine's own clock. */
    private fun routineTime() = max(0f, clock - LEAD)

    private fun ebbAt(r: Routine) = LEAD + r.duration - EBB_OVERLAP

    private fun endOf(r: Routine) = ebbAt(r) + OUT_DUR

    /** How far the incoming wave has got, 0 to 1. */
    private fun inK() = ease(clock / IN_DUR)

    /** How far the water has ebbed, 0 to 1. */
    private fun outK(r: Routine) = smoother((clock - ebbAt(r)) / OUT_DUR)

    /** The incoming wave's front, dp along a played line [seaDp] long: from off its left end to past the thumb. */
    private fun frontDp(seaDp: Float) = -6f + (seaDp + 12f) * inK()

    /** The ebbing water's edge, dp: from past the thumb end back to off the left end. */
    private fun edgeDp(r: Routine, seaDp: Float) =
        seaDp + DRAIN_BACK_DP * 0.6f - (seaDp + DRAIN_BACK_DP * 1.2f) * outK(r)

    /** How much of the sea's depth has come in at [xd] dp along the line: 0 just the line, 1 the full sea. */
    private fun fill(r: Routine, xd: Float, seaDp: Float): Float {
        val inF = smoother((frontDp(seaDp) - xd) / FILL_BACK_DP + 0.15f)
        val outF = if (clock < ebbAt(r)) 1f else smoother((edgeDp(r, seaDp) - xd) / DRAIN_BACK_DP + 0.2f)
        return min(inF, outF)
    }

    /** How strongly the wave shows: it builds as it sets off and dies as it reaches the thumb end. */
    private fun waveAmp(seaDp: Float) =
        if (clock > IN_DUR + 0.4f) 0f
        else ease(clock / 0.35f) * (1f - smoother((frontDp(seaDp) - (seaDp - 18f)) / 22f))

    /**
     * The incoming wave, dp above calm at [xd]: a crest leaning forward (steep in front, a long
     * back) with a little trough behind it.
     */
    private fun wave(xd: Float, seaDp: Float): Float {
        val amp = CREST_DP * waveAmp(seaDp)
        if (amp <= 0f) return 0f
        val d = xd - frontDp(seaDp)
        val crest = if (d > 0f) exp(-(d / 2.2f) * (d / 2.2f)) else exp(-(d / 7f) * (d / 7f))
        val behind = (d + 11f) / 5f
        return amp * (crest - 0.22f * exp(-behind * behind))
    }

    /** The water sliding back out: a low, soft swell riding the receding edge, dp. */
    private fun backwash(r: Routine, xd: Float, seaDp: Float): Float {
        if (clock < ebbAt(r)) return 0f
        val k = sin(PI.toFloat() * outK(r))
        val d = (xd - (edgeDp(r, seaDp) - DRAIN_BACK_DP * 0.45f)) / 10f
        return BACKWASH_DP * k * exp(-d * d)
    }

    /**
     * Debug builds only: system properties for trying the routines out. `debug.whalesong.routine`
     * (0 surface, 1 fluke, 2 cruise, 3 breach, 4 dolphins) picks every sighting's routine and
     * `debug.whalesong.gap` sets the seconds between sightings and `debug.whalesong.mirror` (1 or
     * 0) forces every sighting to run mirrored or not, e.g.
     * `adb shell setprop debug.whalesong.routine 3`.
     */
    private fun debugProp(name: String): String? {
        if (!org.oxycblt.auxio.BuildConfig.DEBUG) return null
        return try {
            val value =
                Class.forName("android.os.SystemProperties")
                    .getMethod("get", String::class.java)
                    .invoke(null, name) as String
            value.ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }

    // --- Geometry, read from the slider every frame so it follows layout and theme changes ---

    private val density
        get() = slider.resources.displayMetrics.density

    private val sliderLoc = IntArray(2)
    private val hostLoc = IntArray(2)

    private fun locateSlider() {
        slider.getLocationInWindow(sliderLoc)
        slider.rootView.getLocationInWindow(hostLoc)
    }

    private fun fraction(): Float {
        val span = slider.valueTo - slider.valueFrom
        return if (span > 0f) ((slider.value - slider.valueFrom) / span).coerceIn(0f, 1f) else 0f
    }

    /** Where the slider ends its played line: this far before the thumb's centre, in px. */
    private fun thumbClearance() = slider.thumbTrackGapSize.toFloat()

    /** The played part of the line, where the whales swim, in dp. */
    private fun seaWidthDp() = (slider.trackWidth * fraction() - thumbClearance()) / density

    /** How visible the seek bar is: the Now Playing panel fades as it collapses. */
    private fun opacity(): Float {
        if (!slider.isShown) return 0f
        var a = 1f
        var v: View? = slider
        while (v != null) {
            a *= v.alpha
            v = v.parent as? View
        }
        return a
    }

    /**
     * The colour behind the seek bar, for the knock-out outlines that keep the whales clear of the
     * water and for the troughs of the ripples, which dip into the line.
     */
    private fun backgroundColour(): Int {
        var v: View? = slider
        while (v != null) {
            when (val bg = v.background) {
                is ColorDrawable -> if (bg.alpha == 255) return bg.color
                is MaterialShapeDrawable -> bg.fillColor?.let { return bg.resolvedTintColor }
            }
            v = v.parent as? View
        }
        return MaterialColors.getColor(slider, com.google.android.material.R.attr.colorSurface)
    }

    /**
     * Draws the running routine over the slider. The routine works in its mockup's own dp (sea from
     * x = 8, calm water at its own y); this maps that onto the bar: [offsetDp] along the played
     * line and [scale] for size.
     */
    private inner class SeaDrawable : Drawable(), Stage {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = Ink()
        private val seaPath = Path()
        private val underPath = Path()
        private val above = Path()
        private var ys = FloatArray(0)
        private var bottoms = FloatArray(0)
        private var fills = FloatArray(0)
        private var shaderColours = IntArray(0)
        private var shaderStops = FloatArray(0)

        /**
         * A horizontal gradient of [colour] whose opacity follows how much sea has come in along
         * the line, from this frame's samples (every few dp is plenty). The paint's own alpha
         * still applies on top.
         */
        fun fillShader(seaStart: Float, colour: Int): Shader {
            val n = count / 4 + 2
            if (shaderColours.size != n) {
                shaderColours = IntArray(n)
                shaderStops = FloatArray(n)
            }
            for (k in 0 until n) {
                val i = min(count - 1, k * 4)
                shaderStops[k] = k / (n - 1f)
                shaderColours[k] = (colour and 0x00ffffff) or ((255 * fills[i]).toInt().coerceIn(0, 255) shl 24)
            }
            val end = seaStart + (n - 1) * 4 * step
            return LinearGradient(seaStart, 0f, end, 0f, shaderColours, shaderStops, Shader.TileMode.CLAMP)
        }
        private var count = 0
        // This frame's mapping, px.
        private var trackLeft = 0f
        private var sampleStart = 0f
        private var waterPx = 0f
        private var step = 1f
        private var unit = 1f
        private var r: Routine? = null

        /** The routine's x for a px x along the line. */
        private fun routineX(px: Float) = flip(((px - trackLeft) / density - offsetDp) / scale + Routine.LEFT)

        override fun surface(x: Float): Float {
            val rt = r ?: return 0f
            val px = trackLeft + (offsetDp + (flip(x) - Routine.LEFT) * scale) * density
            val f = (px - sampleStart) / step
            if (count == 0 || f < 0f || f > count - 1) return rt.water
            val i = f.toInt().coerceAtMost(count - 2)
            val y = lerp(ys[i], ys[i + 1], f - i)
            return rt.water + (y - waterPx) / unit
        }

        override fun draw(canvas: Canvas) {
            val rt = routine ?: return
            r = rt
            val d = density
            locateSlider()
            val sliderX = (sliderLoc[0] - hostLoc[0]).toFloat()
            val sliderY = (sliderLoc[1] - hostLoc[1]).toFloat()
            trackLeft = sliderX + slider.trackSidePadding
            val cy = sliderY + slider.height / 2f
            val half = slider.trackHeight / 2f
            waterPx = cy - half
            val thumbX = trackLeft + slider.trackWidth * fraction()
            // Exactly the slider's own played line: from a cap's width before the track to the
            // thumb's gap.
            val seaStart = trackLeft - half
            val seaEnd = thumbX - thumbClearance()
            // WhaleSong 1.5: the sea runs a little deeper than the line, below the same surface,
            // so there's more water to slosh about. Its rounded ends grow to match.
            // WhaleSong: only as deep as the water that has come in (see fill()).
            val fullCap = (cy + half + SEA_DEEPER_DP * d - waterPx) / 2f
            if (seaEnd - seaStart < 2f * fullCap) return
            val seaDp = (seaEnd - seaStart) / d
            unit = scale * d
            step = d
            val fade = if (fadeFrom >= 0f) 1f - smoother((clock - fadeFrom) / FADE) else 1f
            ink.alpha = opacity() * fade
            if (ink.alpha <= 0.01f) return
            ink.update(
                (slider as? WavySlider)?.waveColor
                    ?: slider.trackActiveTintList.getColorForState(slider.drawableState, 0),
                backgroundColour(),
            )

            // The water, sampled every dp along the played line.
            val t = routineTime()
            rt.prepare(t)
            rt.sea.prepare(t)
            sampleStart = seaStart
            count = ((seaEnd - seaStart) / step).toInt() + 2
            if (ys.size < count) {
                ys = FloatArray(count + 64)
                bottoms = FloatArray(count + 64)
                fills = FloatArray(count + 64)
            }
            for (i in 0 until count) {
                val px = min(seaStart + i * step, seaEnd)
                val x = routineX(px)
                val xd = (px - seaStart) / d
                val f = fill(rt, xd, seaDp)
                val calmPatch = rt.calm(x)
                var h = rt.mound(x) + rt.sea.height(x) * (1f - 0.85f * calmPatch) + 0.5f * calmPatch
                h *= scale // the routine's dp to the bar's
                h = max(-1.6f, h) // a trough can only eat into the line so far
                // The routine's water moves only where the sea has come in; the tide's own wave
                // and backwash ride on top.
                h = h * f + wave(xd, seaDp) + backwash(rt, xd, seaDp)
                h *= ease(xd / 8f) * ease((seaDp - xd) / 8f) * fade // calm at the line's ends
                ys[i] = waterPx - h * d
                fills[i] = f
                bottoms[i] = cy + half + SEA_DEEPER_DP * d * f
            }

            canvas.save()
            canvas.clipRect(seaStart, 0f, seaEnd, bounds.height().toFloat())

            // The routine's own coordinates.
            val toRoutine = { c: Canvas ->
                c.translate(trackLeft + offsetDp * d, waterPx)
                c.scale(unit, unit)
                c.translate(-Routine.LEFT, -rt.water)
                if (mirrored) {
                    c.translate(Routine.LEFT + Routine.SEA_END, 0f)
                    c.scale(-1f, 1f)
                }
            }

            // Take the line's played part away: the sea is drawn in its place.
            canvas.restore()
            canvas.save()
            canvas.clipRect(seaStart - 2f, 0f, thumbX - slider.thumbWidth / 2f - 1f, bounds.height().toFloat())
            canvas.drawRect(seaStart - 2f, cy - half - 1f, seaEnd + half, cy + half + 1f, ink.fill(paint, ink.bg))
            canvas.restore()
            canvas.save()
            canvas.clipRect(seaStart, 0f, seaEnd, bounds.height().toFloat())

            canvas.save()
            toRoutine(canvas)
            rt.behind(canvas, t, this, ink, paint)
            canvas.restore()

            // The whales, only where they are above the water.
            above.reset()
            above.moveTo(seaStart, 0f)
            for (i in 0 until count) above.lineTo(min(seaStart + i * step, seaEnd), ys[i] + 0.3f * unit)
            if (rt.beyondThumb) {
                // WhaleSong: the Kraken, past the sea, stands on the top of the line.
                above.lineTo(seaEnd, waterPx)
                above.lineTo(bounds.width().toFloat(), waterPx)
                above.lineTo(bounds.width().toFloat(), 0f)
                canvas.restore() // out of the sea's own clip, for now
                canvas.save()
            } else {
                above.lineTo(seaEnd, 0f)
            }
            above.close()
            canvas.save()
            canvas.clipPath(above)
            toRoutine(canvas)
            rt.whales(canvas, t, this, ink, paint)
            canvas.restore()
            if (rt.beyondThumb) {
                canvas.restore()
                canvas.save()
                canvas.clipRect(seaStart, 0f, seaEnd, bounds.height().toFloat())
            }

            // The sea: the played line, its top edge the water, its bottom as deep as the water
            // that has come in. Where none has, it is exactly the line.
            val capL = (bottoms[0] - waterPx) / 2f
            val capR = (bottoms[count - 1] - waterPx) / 2f
            seaPath.reset()
            seaPath.moveTo(seaStart + capL, bottoms[0])
            seaPath.arcTo(seaStart, waterPx, seaStart + 2f * capL, bottoms[0], 90f, 180f, false)
            for (i in 0 until count) {
                val px = min(seaStart + i * step, seaEnd)
                if (px < seaStart + capL || px > seaEnd - capR) continue
                seaPath.lineTo(px, ys[i])
            }
            seaPath.lineTo(seaEnd - capR, waterPx)
            seaPath.arcTo(seaEnd - 2f * capR, waterPx, seaEnd, bottoms[count - 1], -90f, 180f, false)
            for (i in count - 1 downTo 0) {
                val px = min(seaStart + i * step, seaEnd)
                if (px < seaStart + capL || px > seaEnd - capR) continue
                seaPath.lineTo(px, bottoms[i])
            }
            seaPath.close()
            canvas.drawPath(seaPath, ink.fill(paint, ink.track))

            // WhaleSong 1.5: faint ripples under the surface, so the deeper sea reads as water.
            // They have no motion of their own: each follows the surface's rise and fall (the
            // swell a whale pushes up, the ripples from its blow and dive), damped with depth.
            // Only where the sea has come in, fading in and out with it.
            canvas.save()
            canvas.clipPath(seaPath)
            for (j in UNDER_DEPTHS_DP.indices) {
                val base = waterPx + UNDER_DEPTHS_DP[j] * d
                val damp = UNDER_DAMPING[j]
                underPath.reset()
                var started = false
                var shown = 0f
                for (i in 0 until count) {
                    val px = min(seaStart + i * step, seaEnd)
                    if (px < seaStart + fullCap || px > seaEnd - fullCap || fills[i] < 0.02f) {
                        started = false
                        continue
                    }
                    val y = base + (ys[i] - waterPx) * damp
                    if (started) underPath.lineTo(px, y) else underPath.moveTo(px, y)
                    started = true
                    shown += fills[i]
                }
                if (shown <= 0f) continue
                // Faded along the line by how much sea there is.
                ink.stroke(paint, ink.foam, UNDER_WIDTH_DP * d, UNDER_OPACITY[j])
                if (fills[0] < 0.999f || fills[count - 1] < 0.999f) paint.shader = fillShader(seaStart, ink.foam)
                canvas.drawPath(underPath, paint)
                paint.shader = null
            }
            canvas.restore()

            // A touch of white on the crest as the wave runs in.
            val crest = waveAmp(seaDp)
            if (crest > 0.01f) {
                val f = seaStart + frontDp(seaDp) * d
                underPath.reset()
                var started = false
                for (i in 0 until count) {
                    val px = min(seaStart + i * step, seaEnd)
                    if (px < f - 5f * d || px > f + 1.2f * d) continue
                    if (started) underPath.lineTo(px, ys[i] + 0.25f * d) else underPath.moveTo(px, ys[i] + 0.25f * d)
                    started = true
                }
                canvas.drawPath(underPath, ink.stroke(paint, ink.foam, 0.6f * d, 0.7f * crest))
            }

            canvas.save()
            toRoutine(canvas)
            rt.front(canvas, t, this, ink, paint)
            canvas.restore()

            canvas.restore()
            paint.shader = null
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private companion object {
        /** How much deeper than the line the sea is drawn, below the same surface. */
        const val SEA_DEEPER_DP = 3f
        /** The ripples under the surface: how far down each lies, how much of the surface's
         * movement it follows, and how strongly it shows. */
        val UNDER_DEPTHS_DP = floatArrayOf(2.3f, 4.6f)
        val UNDER_DAMPING = floatArrayOf(0.6f, 0.35f)
        val UNDER_OPACITY = floatArrayOf(0.45f, 0.28f)
        const val UNDER_WIDTH_DP = 0.75f
        const val POLL_MS = 1_000L
        const val QUEUE_DELAY_MS = 400L
        const val MIN_GAP_MS = 20_000L
        const val MAX_GAP_MS = 60_000L
        /** The sea every routine was designed in, dp. */
        const val SEA_DP = Routine.SEA_END - Routine.LEFT
        /** Below this much played line the whales would be too small to read. */
        const val MIN_SEA_DP = SEA_DP * 0.55f
        /** Seconds to fade out a sighting ended early. */
        const val FADE = 0.5f
        // The tide, as tuned in art/sighting-tide-mockup.html.
        /** Seconds for the incoming wave to cross the line, and before the routine starts. */
        const val IN_DUR = 1.8f
        const val LEAD = 0.8f
        /** The wave's height, and how far behind its front the sea reaches full depth, dp. */
        const val CREST_DP = 1.6f
        const val FILL_BACK_DP = 18f
        /** When (of the way across) the wave laps against the thumb end, and how hard, dp. */
        const val LAP_AT = 0.82f
        const val LAP_DP = 1f
        /** WhaleSong: this many summons within this long bring the Kraken. */
        const val KRAKEN_PRESSES = 5
        const val KRAKEN_WINDOW_MS = 2_000L
        /** How often a sighting past halfway through the song comes from the other side. */
        const val MIRROR_CHANCE = 0.5f
        /** The ebb starts this long before the routine ends, and takes this long, s. */
        const val EBB_OVERLAP = 2.5f
        const val OUT_DUR = 3.5f
        /** The ebbing water's shelving edge, and the soft swell along it, dp. */
        const val DRAIN_BACK_DP = 34f
        const val BACKWASH_DP = 0.7f
        val NO_SONG = Any()
    }
}
