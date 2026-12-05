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
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.random.Random

/**
 * The Kraken, summoned by pressing the whale-sighting button too often too quickly. Tentacle tips,
 * then a bulbous head, come up out of the unplayed part of the line beyond the thumb; it hauls
 * itself over the thumb into the sea, its tentacles slapping down ahead of it; it looks this way
 * and that with one great yellow eye and glares at you; then it sinks slowly until only its raised
 * tentacles are left, and they whip down into the water all at once in a burst of spray. Tuned in
 * art/kraken-mockup.html.
 *
 * It is the one routine that leaves the sea: [beyondThumb] tells the stage to let it draw past the
 * thumb, above the top of the line. [home] is where it comes up, in the routine's units: as far
 * beyond the thumb as the mockup has it, or nearer where the line has less room left.
 */
internal class KrakenRoutine(private val home: Float) : Routine() {
    override val water = 28f
    override val beyondThumb = true
    override val duration: Float

    private class Drop(val at: Float, val x: Float, val vx: Float, val vy: Float, val size: Float)

    private val drops = ArrayList<Drop>()

    init {
        val r = Random(Random.nextInt())
        val s = SIZE
        fun ev(t: Float, x: Float, a: Float, sigma: Float) = sea.add(t, x, a * SPRAY, sigma)
        fun burst(t: Float, x: Float, n: Int, v: Float, spread: Float, dir: Float) {
            repeat((n * SPRAY).roundToInt()) {
                val side = if (r.nextFloat() < 0.5f) -1f else 1f
                drops +=
                    Drop(
                        t + r.nextFloat() * 0.1f,
                        x + side * r.nextFloat() * spread,
                        side * (2f + r.nextFloat() * 9f) * s + dir * 4f,
                        (v * 0.6f + r.nextFloat() * v) * s,
                        0.35f + r.nextFloat() * 0.6f,
                    )
            }
        }
        // Climbing over: its leading tentacles slap down into the sea, then its body slides in.
        val c = T_CLIMB
        for ((dt, x) in listOf(0.45f to 128f, 0.7f to 118f, 0.95f to 134f)) {
            ev(c + dt, x, 1.3f * s, 3f)
            burst(c + dt, x, 6, 14f, 2f, -1f)
        }
        ev(c + CLIMB * 0.7f, 126f, 2.4f * s, 6f)
        burst(c + CLIMB * 0.7f, 130f, 10, 16f, 6f, -1f)
        // Settling in: a slow swell.
        ev(T_LOOK + 0.1f, SEA_X, 1.6f * s, 8f)
        ev(T_SINK + 0.3f, SEA_X, 1.4f * s, 9f)
        // The whip: every tentacle into the water at once, a wall of spray, the biggest ripples.
        val w = T_GONE
        ev(w, SEA_X, 5f * s, 10f)
        for (dx in floatArrayOf(-26f, -16f, 16f, 26f)) ev(w + 0.05f, SEA_X + dx * s, 2f * s, 4f)
        for (dx in floatArrayOf(-28f, -20f, -12f, 12f, 20f, 28f)) {
            burst(w - 0.03f, SEA_X + dx * s, 9, 26f, 4f, sign(dx))
        }
        burst(w, SEA_X, 16, 34f, 8f, 0f)
        duration = T_GONE + 2.8f
    }

    // --- Where it is -------------------------------------------------------------------------

    /** The base of its head, where the tentacles join: x, and depth below what it stands on. */
    private var bodyX = 0f
    private var bodyDepth = 0f

    private fun placeBody(tk: Float) {
        val s = SIZE
        var x = home
        var depth = lerp(36f, 3f, smoother((tk - T_RISE - 0.5f) / (RISE - 0.5f))) * s
        if (tk > T_CLIMB) {
            val u = (tk - T_CLIMB) / CLIMB
            x = lerp(home, SEA_X, smoother(u))
            depth = 3f * s - 8f * s * bump(u) // up and over the thumb
        }
        if (tk > T_LOOK) {
            val a = tk - T_LOOK
            x = SEA_X + 2f * sin(a * 1.3f) * smoother(a / 0.6f)
            depth = 3f * s + 0.8f * sin(a * 2.4f) * smoother(a / 0.6f)
        }
        if (tk > T_SINK) depth += 34f * s * smoother((tk - T_SINK) / SINK).pow(1.15f)
        bodyX = x
        bodyDepth = depth
    }

    /** Where it is looking (-1 left, 1 right, 0 at you), and how far its eyelid is down (0..1). */
    private var lookDir = 0f
    private var lid = 0f

    private fun look(tk: Float) {
        val a = tk - T_LOOK
        if (tk < T_CLIMB) {
            lookDir = 0.6f
            lid = 0.15f
            return
        }
        if (a < 0f) {
            lookDir = lerp(0.6f, -1f, smoother((tk - T_CLIMB) / CLIMB))
            lid = 0.25f
            return
        }
        val f = min(1f, a / LOOK)
        var i = 0
        while (i < LOOK_KEYS.size - 2 && LOOK_KEYS[i + 1][0] <= f) i++
        val k0 = LOOK_KEYS[i]
        val k1 = LOOK_KEYS[i + 1]
        val k = smoother((f - k0[0]) / (k1[0] - k0[0]))
        val blink = max(0f, 1f - abs(a - LOOK * 0.45f) / 0.09f) // one slow blink
        lookDir = lerp(k0[1], k1[1], k)
        lid = max(lerp(k0[2], k1[2], k), blink)
    }

    // --- Tentacles ---------------------------------------------------------------------------
    // Eight, joined along the base of its head. Each is a chain of segments whose direction runs
    // from a base angle, through a curl that grows towards the tip, plus a travelling wave: a pose
    // per beat (up while it rises; reaching over the thumb while it climbs; fanned and writhing
    // while it looks; raised while it sinks; whipped down at the end), blended from one to the next.

    private class Tentacle {
        val path = Path()
        /** Its two sides from [ROOT] segments out to the tip: the outline, open at the root. */
        val outer = Path()
        val px = FloatArray(SEG + 1)
        val py = FloatArray(SEG + 1)
        val ix = FloatArray(SEG + 1)
        val iy = FloatArray(SEG + 1)
        var w0 = 0f
    }

    private val tentacles = Array(N_T) { Tentacle() }
    private val lx = FloatArray(SEG + 1)
    private val ly = FloatArray(SEG + 1)
    private val rx = FloatArray(SEG + 1)
    private val ry = FloatArray(SEG + 1)

    /** This tentacle's pose at [tk]: base angle, curl and wave, degrees. */
    private fun pose(i: Int, tk: Float, out: FloatArray) {
        val f = i / (N_T - 1f)
        val spread = lerp(-35f, 35f, f)
        val left = f < 0.5f
        val sgn = if (i % 2 == 1) 1f else -1f
        var a = -90f + spread
        var curl = sgn * 70f
        var wave = 16f
        for (step in 0 until 4) {
            val qa: Float
            val qc: Float
            val qw: Float
            val k: Float
            when (step) {
                0 -> { // reaching over the thumb
                    qa = if (left) -200f + f * 30f else 10f + f * 20f
                    qc = sgn * if (left) 25f else 35f
                    qw = if (left) 8f else 10f
                    k = smoother((tk - (T_CLIMB - 0.2f)) / 0.6f)
                }
                1 -> { // fanned out and writhing
                    qa = -90f + spread * 2.3f
                    qc = sgn * 95f
                    qw = 30f * MENACE
                    k = smoother((tk - (T_LOOK - 0.3f)) / 0.7f)
                }
                2 -> { // raised as it sinks
                    qa = -90f + spread * 0.6f
                    qc = sgn * 40f
                    qw = 12f * MENACE
                    k = smoother((tk - (T_SINK - 0.2f)) / 0.8f)
                }
                else -> { // whipped down, accelerating
                    qa = if (left) -215f + f * 20f else 25f + f * 20f
                    qc = sgn * 15f
                    qw = 0f
                    k = ((tk - T_WHIP) / WHIP).coerceIn(0f, 1f).pow(2.2f)
                }
            }
            if (k <= 0f) break
            a = lerp(a, qa, k)
            curl = lerp(curl, qc, k)
            wave = lerp(wave, qw, k)
        }
        out[0] = a
        out[1] = curl
        out[2] = wave
    }

    private val poseOut = FloatArray(3)

    private fun build(q: Tentacle, tk: Float, i: Int, bx: Float, by: Float, len: Float, w0: Float) {
        pose(i, tk, poseOut)
        val (pa, curl, wave) = poseOut
        var x = bx
        var y = by
        q.px[0] = x
        q.py[0] = y
        val step = len / SEG
        for (j in 1..SEG) {
            val g = j / SEG.toFloat()
            val a =
                (pa +
                    curl * g.pow(1.6f) +
                    wave * g * sin(tk * 2f * PI.toFloat() * 0.55f + i * 1.7f - j * 0.42f)) / DEG
            x += cos(a) * step
            y += sin(a) * step
            q.px[j] = x
            q.py[j] = y
        }
        // A filled taper along the chain.
        for (j in 0..SEG) {
            val j0 = max(0, j - 1)
            val j1 = min(SEG, j + 1)
            val dx = q.px[j1] - q.px[j0]
            val dy = q.py[j1] - q.py[j0]
            val n = hypot(dx, dy).takeIf { it > 0f } ?: 1f
            val w = w0 * (1f - 0.88f * j / SEG) / 2f
            lx[j] = q.px[j] - dy / n * w
            ly[j] = q.py[j] + dx / n * w
            rx[j] = q.px[j] + dy / n * w
            ry[j] = q.py[j] - dx / n * w
        }
        val inner = curl > 0f
        for (j in 0..SEG) {
            q.ix[j] = if (inner) rx[j] else lx[j]
            q.iy[j] = if (inner) ry[j] else ly[j]
        }
        q.w0 = w0
        val p = q.path
        p.rewind()
        p.moveTo(lx[0], ly[0])
        for (j in 1..SEG) p.lineTo(lx[j], ly[j])
        for (j in SEG downTo 0) p.lineTo(rx[j], ry[j])
        p.close()
        val o = q.outer
        o.rewind()
        o.moveTo(lx[ROOT], ly[ROOT])
        for (j in ROOT + 1..SEG) o.lineTo(lx[j], ly[j])
        for (j in SEG downTo ROOT) o.lineTo(rx[j], ry[j])
    }

    // --- Drawing -----------------------------------------------------------------------------

    private var coloursFor = 0L
    private var body = 0
    private var back = 0
    private var sucker = 0
    private var spot = 0

    private fun colours(ink: Ink) {
        val key = (ink.track.toLong() shl 32) or (ink.bg.toLong() and 0xffffffffL)
        if (key == coloursFor && body != 0) return
        coloursFor = key
        body = Ink.mix(ink.track, RED, 0.55f)
        back = Ink.mix(body, ink.bg, 0.3f)
        sucker = Ink.mix(body, Color.WHITE, 0.55f)
        spot = Ink.mix(body, Color.BLACK, 0.25f)
    }

    private val eye = Path()
    private val brow = Path()

    override fun whales(c: Canvas, t: Float, stage: Stage, ink: Ink, paint: Paint) {
        if (t < T_RISE || t > T_GONE + 0.05f) return
        colours(ink)
        val s = SIZE
        placeBody(t)
        val floor = if (bodyX <= SEA_END) stage.surface(bodyX) else water
        val by = floor + bodyDepth
        val sinkK = if (t > T_SINK) smoother((t - T_SINK) / SINK) else 0f
        // Tentacles lengthen as it sinks, so they still stand out of the water above it.
        val grow = 1f + 1.05f * sinkK
        for (i in 0 until N_T) {
            val bx = bodyX + lerp(-8.5f, 8.5f, i / (N_T - 1f)) * s
            val sw = sin(i * 2.3f + 1f)
            val len = (20f + 7f * sw * sw) * s * grow
            build(tentacles[i], t, i, bx, by - 0.5f, len, (if (i % 2 == 0) 2.9f else 2.4f) * s)
        }
        // The knock-out outline goes round the whole animal first, so none falls between the head
        // and the tentacles' roots; they grow out of it seamlessly, in its own colour.
        ink.stroke(paint, ink.bg, 1.1f)
        for (q in tentacles) c.drawPath(q.path, paint)
        c.save()
        c.translate(bodyX, by)
        c.scale(s, s)
        c.drawPath(HEAD, ink.stroke(paint, ink.bg, 1.2f / s))
        c.restore()
        // Back tentacles, the head, then the front tentacles over it. The back ones darken away
        // from the root.
        for (i in 1 until N_T step 2) {
            val q = tentacles[i]
            ink.fill(paint, back)
            paint.shader =
                LinearGradient(q.px[0], q.py[0], q.px[ROOT + 2], q.py[ROOT + 2], body, back, Shader.TileMode.CLAMP)
            c.drawPath(q.path, paint)
            paint.shader = null
        }
        c.save()
        c.translate(bodyX, by)
        c.scale(s, s)
        c.drawPath(HEAD, ink.fill(paint, body))
        c.save()
        c.clipPath(HEAD)
        ink.fill(paint, spot)
        for (k in SPOTS.indices step 3) c.drawCircle(SPOTS[k], SPOTS[k + 1], SPOTS[k + 2], paint)
        c.restore()
        // One great eye: a yellow iris, a slit pupil that looks about, a lid that narrows and blinks.
        look(t)
        c.drawCircle(EYE_X, EYE_Y, EYE_R, ink.fill(paint, IRIS))
        val pw = 0.75f + 0.35f * (1f - abs(lookDir))
        val ph = EYE_R * 0.78f
        val pcx = EYE_X + lookDir * 1.5f
        c.drawOval(pcx - pw, EYE_Y + 0.2f - ph, pcx + pw, EYE_Y + 0.2f + ph, ink.fill(paint, PUPIL))
        c.drawCircle(EYE_X - 1.2f + lookDir * 0.6f, EYE_Y - 1.6f, 0.55f, ink.fill(paint, Color.WHITE, 0.6f))
        if (lid > 0.01f) {
            c.save()
            eye.rewind()
            eye.addCircle(EYE_X, EYE_Y, EYE_R + 0.15f, Path.Direction.CW)
            c.clipPath(eye)
            val top = EYE_Y - EYE_R - 1f
            c.drawRect(
                EYE_X - EYE_R - 1f,
                top,
                EYE_X + EYE_R + 1f,
                top + (EYE_R * 2f + 1f) * lid + 0.6f,
                ink.fill(paint, spot),
            )
            c.restore()
        }
        c.drawCircle(EYE_X, EYE_Y, EYE_R, ink.stroke(paint, spot, 0.6f))
        // A heavy brow over it, angled down: it is not pleased.
        brow.rewind()
        brow.moveTo(EYE_X - EYE_R - 0.6f, EYE_Y - EYE_R - 0.2f)
        brow.quadTo(EYE_X, EYE_Y - EYE_R - 1.6f, EYE_X + EYE_R + 1f, EYE_Y - EYE_R + 1.2f)
        c.drawPath(brow, ink.stroke(paint, spot, 1.1f))
        c.restore()
        for (i in 0 until N_T step 2) {
            val q = tentacles[i]
            // Outlined where they cross the head and each other, but not at the root.
            c.drawPath(q.outer, ink.stroke(paint, ink.bg, 1.1f))
            c.drawPath(q.path, ink.fill(paint, body))
            // Suckers along the inside of the curl.
            ink.fill(paint, sucker)
            var j = 3
            while (j < SEG - 3) {
                val w = q.w0 * (1f - 0.88f * j / SEG)
                c.drawCircle(
                    lerp(q.ix[j], q.px[j], 0.35f),
                    lerp(q.iy[j], q.py[j], 0.35f),
                    max(0.18f, w * 0.17f),
                    paint,
                )
                j += 2
            }
        }
    }

    override fun front(c: Canvas, t: Float, stage: Stage, ink: Ink, paint: Paint) {
        // Spray: thrown up where the tentacles slap in, and the burst as they whip down.
        ink.fill(paint, ink.spray, 0.9f)
        for (d in drops) {
            val a = t - d.at
            if (a <= 0f || a > 2f) continue
            val y = water - d.vy * a + 0.5f * G_DROP * a * a
            if (y > water + 0.5f) continue
            val rx = d.size * 0.75f
            val ry = d.size * (0.9f + abs(d.vy - G_DROP * a) / 90f)
            val x = d.x + d.vx * a
            c.drawOval(x - rx, y - ry, x + rx, y + ry, paint)
        }
    }

    companion object {
        // As tuned in the mockup.
        const val RISE = 2.5f
        const val CLIMB = 3.5f
        const val LOOK = 4.5f
        const val SINK = 3f
        const val WHIP = 0.35f
        const val SIZE = 2f
        const val MENACE = 1f
        const val SPRAY = 1.3f
        /** Its clock when the first tip shows, and when each beat starts. */
        const val T_RISE = 0.2f
        const val T_CLIMB = T_RISE + RISE
        const val T_LOOK = T_CLIMB + CLIMB
        const val T_SINK = T_LOOK + LOOK
        const val T_WHIP = T_SINK + SINK
        const val T_GONE = T_WHIP + WHIP
        /** How much bigger it is than the 1.35 it was first designed at; its placing scales with it. */
        private const val GROWN = SIZE / 1.35f
        /** Where it settles in the sea: far enough from the thumb that its tentacles stay over water. */
        val SEA_X = max(64f, SEA_END - 38f * GROWN)
        /**
         * Where it comes up: this far past the thumb, room for its head; but at least this far short
         * of the line's end, and never nearer the thumb than [HOME_MIN_PAST_THUMB].
         */
        const val HOME_PAST_THUMB = 26f * GROWN
        const val HOME_FROM_END = 16f * GROWN
        const val HOME_MIN_PAST_THUMB = 6f
        const val G_DROP = 55f
        const val N_T = 8
        const val SEG = 18
        /** Segments from the root before a tentacle has an outline of its own. */
        const val ROOT = 4
        const val EYE_X = -3.6f
        const val EYE_Y = -8.5f
        const val EYE_R = 3.6f
        val RED = Color.rgb(0xb2, 0x3a, 0x48)
        val IRIS = Color.rgb(0xf4, 0xc5, 0x42)
        val PUPIL = Color.rgb(0x1a, 0x10, 0x06)
        val HEAD = Humpback.svgPath("M-11,1 C-12.5,-9 -7.5,-22 1.5,-21.5 C10.5,-21 12.5,-9 11,1 C5,2.4 -5,2.4 -11,1 Z")
        /** Mottling on its head: x, y, radius. */
        val SPOTS =
            floatArrayOf(5f, -15f, 1.3f, 7.5f, -10f, 0.9f, 2f, -18.5f, 0.8f, -6f, -15.5f, 0.9f, 8f, -5f, 1.1f, -1f, -4f, 0.7f)
        /** The look-around: of the way through it, which way it looks, how far its lid is down. */
        val LOOK_KEYS =
            arrayOf(
                floatArrayOf(0f, -1f, 0.25f),
                floatArrayOf(0.18f, -1f, 0.25f),
                floatArrayOf(0.32f, 1f, 0.2f),
                floatArrayOf(0.52f, 1f, 0.2f),
                floatArrayOf(0.64f, 0f, 0.1f),
                floatArrayOf(0.8f, 0f, 0.55f),
                floatArrayOf(1f, 0.3f, 0.45f),
            )
    }
}
