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
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.random.Random

/**
 * The bottlenose dolphin, drawn side-on, facing +x, in body units (about 47 beak to fluke tip): a
 * short, stubby beak with a rounded tip, a rounded melon, a tall hooked dorsal fin, broad flippers,
 * a slim tail stock and swept flukes (the far lobe shorter). Dark above, pale below. Shapes come
 * from art/whale-dolphin-mockup.html.
 */
internal object Bottlenose {
    const val BODY_D =
        "M21.6,0.4 C21.8,-0.3 21.2,-0.8 20.3,-0.9 C19.2,-1 17.9,-0.95 17,-1.05 " +
            "C15.9,-1.2 15.3,-1.9 14.6,-2.6 C13.2,-3.8 9.5,-4.3 4,-4.2 " +
            "C1.8,-4.8 -1.2,-8.2 -5.4,-10.9 Q-6.6,-11.5 -6.1,-10.5 C-4.9,-8.4 -4.6,-6.2 -6.6,-3.7 " +
            "C-10.6,-2.8 -14.5,-1.5 -18,-0.7 C-19.8,-1.3 -22.4,-3.4 -25.6,-4.4 " +
            "Q-24.2,-1.8 -22.4,-0.05 Q-24,2 -25,3.8 C-22.2,2.8 -19.8,1.2 -18,0.7 " +
            "C-14,1.5 -9,2.9 -3,3.7 C2,4.3 8,4.1 12,2.9 C14.4,2.2 15.8,1.6 17.2,1.5 " +
            "C18.8,1.4 20.4,1.5 21.1,1.3 C21.5,1.1 21.7,0.8 21.6,0.4 Z"
    /** The pale underside, clipped to the body. */
    const val BELLY_D =
        "M23,1 C19.5,1.15 16.8,1.4 14,1.5 C8,1.9 2,1.6 -4,2.2 C-9,2.6 -13,1.6 -17,0.75 " +
            "L-26,6 L-26,12 L23,12 Z"
    const val MOUTH_D = "M21.3,0.4 Q18.6,0.65 15.9,0.2"
    const val FLIPPER_D = "M11,2.6 C9.6,4.2 8,6.4 6,7.8 Q5.3,8.2 5.6,7.4 C6.6,5.6 7.8,3.9 8.7,2.9 Z"
    const val EYE_X = 13.7f
    const val EYE_Y = -0.5f
    /** Nose to fluke tip, body units. */
    const val LENGTH = 47f
    /** The body flexes behind here, more and more towards the tail. */
    private const val BEND_AT = -4f

    val mouth: Path by lazy { Humpback.svgPath(MOUTH_D) }
    val flipper: Path by lazy { Humpback.svgPath(FLIPPER_D) }

    private val bodies = HashMap<Int, Path>()
    private val bellies = HashMap<Int, Path>()

    /** The body bent by [deg] along its length, to the nearest degree (cached). */
    fun body(deg: Float) = bent(bodies, BODY_D, deg)

    fun belly(deg: Float) = bent(bellies, BELLY_D, deg)

    /**
     * Every point behind [BEND_AT] turned about it, by an angle that grows towards the flukes, so
     * the body curves smoothly rather than hinging.
     */
    private fun bent(cache: HashMap<Int, Path>, d: String, deg: Float): Path {
        val key = deg.roundToInt()
        return cache.getOrPut(key) {
            val a = key / DEG
            Humpback.svgPath(d) { p ->
                val x = p[0]
                val y = p[1]
                if (x < BEND_AT) {
                    val th = a * min(1f, (BEND_AT - x) / 20f)
                    val dx = x - BEND_AT
                    p[0] = BEND_AT + dx * cos(th) - y * sin(th)
                    p[1] = dx * sin(th) + y * cos(th)
                }
            }
        }
    }

    /** Draws a dolphin [scale] dp per body unit, already placed and turned on [c]. */
    fun draw(c: Canvas, scale: Float, bend: Float, ink: Ink, paint: Paint) {
        val shape = body(bend)
        c.drawPath(shape, ink.stroke(paint, ink.bg, 1.4f / scale))
        c.drawPath(shape, ink.fill(paint, ink.track))
        c.save()
        c.clipPath(shape)
        c.drawPath(belly(bend), ink.fill(paint, ink.flip, 0.85f))
        c.restore()
        c.drawPath(flipper, ink.fill(paint, ink.track))
        c.drawPath(flipper, ink.stroke(paint, ink.bg, 0.35f))
        c.drawPath(mouth, ink.stroke(paint, ink.line, 0.4f, 0.6f))
        c.drawCircle(EYE_X, EYE_Y, 0.42f, ink.fill(paint, ink.line))
    }
}

// --- Leaping dolphins
// ------------------------------------------------------------------------------

/**
 * A small pod of bottlenose dolphins travelling fast along the line, leaping one after another:
 * each leap rises steeply, hangs for a moment at the top and tips back in, throwing up a little
 * splash and sending out ripples where it leaves the water and where it goes back in. The calf
 * keeps to the back. Every leap stays inside the sea; between leaps, and once they near the thumb
 * end, they swim on under water. Tuned in art/whale-dolphin-mockup.html.
 */
internal class LeapRoutine : Routine() {
    override val water = 28f

    private class Leap(
        val i: Int,
        val t0: Float,
        val x0: Float,
        val span: Float,
        val h: Float,
        val k: Float,
    )

    private class Drop(val at: Float, val x: Float, val vx: Float, val vy: Float, val size: Float)

    private val leaps = ArrayList<Leap>()
    private val drops = ArrayList<Drop>()
    override val duration: Float

    init {
        val r = Random(Random.nextInt())
        val period = LEAP_S + UNDER_S
        val span = SPEED * LEAP_S
        for (i in 0 until POD) {
            for (n in 0 until 40) {
                // A little irregular, as real swimmers are.
                val t0 = 0.4f + PHASE[i] + n * period + (r.nextFloat() - 0.5f) * 0.12f
                val x0 = START[i] + SPEED * t0
                val len = SIZE_DP * Bottlenose.LENGTH * K[i]
                if (x0 < LEFT + 4f + len * 0.3f) continue
                if (x0 + span > SEA_END - 4f - len * 0.3f) break
                val leap =
                    Leap(i, t0, x0, span, HEIGHT * K[i] * (0.85f + r.nextFloat() * 0.3f), K[i])
                leaps += leap
                // It breaks the surface going up, and again coming down: a hump of water each time,
                // and a splash.
                for (down in listOf(false, true)) {
                    val s = crossing(leap, down)
                    val t = t0 + s * LEAP_S
                    val x = x0 + span * s
                    sea.add(
                        t,
                        x,
                        (if (down) 1.4f else 1.1f) * K[i] * SPLASH,
                        if (down) 3.5f else 3f,
                    )
                    val dir = if (down) -1f else 1f
                    repeat((9 * SPLASH * K[i]).roundToInt()) {
                        val side = if (r.nextFloat() < 0.5f) -1f else 1f
                        drops +=
                            Drop(
                                t + r.nextFloat() * 0.12f,
                                x + side * r.nextFloat() * 3f * K[i],
                                (side * (2f + r.nextFloat() * 7f) + dir * 6f) * K[i],
                                (14f + r.nextFloat() * 16f) * K[i],
                                0.3f + r.nextFloat() * 0.45f,
                            )
                    }
                }
            }
        }
        duration = (leaps.maxOfOrNull { it.t0 + LEAP_S } ?: 2f) + 2.6f
        // Further back in the pod first, so the leader is drawn in front.
        leaps.sortByDescending { it.i }
    }

    /**
     * The leap's height profile, 0 at either end and 1 at the top; flatter on top than a parabola.
     */
    private fun arc(s: Float) = 1f - abs(2f * s - 1f).pow(HANG)

    /** Where along its leap (0..1) a dolphin's middle crosses the surface, up or down. */
    private fun crossing(l: Leap, down: Boolean): Float {
        val u = (1f - DIP / (l.h + DIP)).pow(1f / HANG)
        return if (down) (1f + u) / 2f else (1f - u) / 2f
    }

    override fun whales(c: Canvas, t: Float, stage: Stage, ink: Ink, paint: Paint) {
        for (l in leaps) {
            val s = (t - l.t0) / LEAP_S
            if (s < 0f || s > 1f) continue
            val hh = l.h + DIP
            val u = 2f * s - 1f
            val x = l.x0 + l.span * s
            val y = water + DIP - hh * arc(s)
            val dy = 2f * HANG * hh * abs(u).pow(HANG - 1f) * sign(u) / l.span
            val scale = SIZE_DP * l.k
            c.save()
            c.translate(x, y)
            c.rotate(atan2(dy, 1f) * DEG)
            c.scale(scale, scale)
            Bottlenose.draw(c, scale, -16f * sin(PI.toFloat() * s), ink, paint)
            c.restore()
        }
    }

    override fun front(c: Canvas, t: Float, stage: Stage, ink: Ink, paint: Paint) {
        // Splashes: droplets thrown up where each dolphin breaks the surface, falling back.
        ink.fill(paint, ink.spray, 0.9f)
        for (d in drops) {
            val a = t - d.at
            if (a <= 0f || a > 1.5f) continue
            val y = water - d.vy * a + 0.5f * G_DROP * a * a
            if (y > water + 0.5f) continue
            val rx = d.size * 0.75f
            val ry = d.size * (0.9f + abs(d.vy - G_DROP * a) / 90f)
            val x = d.x + d.vx * a
            c.drawOval(x - rx, y - ry, x + rx, y + ry, paint)
        }
    }

    private companion object {
        // As tuned in the mockup.
        const val SPEED = 30f
        const val LEAP_S = 1.45f
        const val UNDER_S = 0.7f
        const val HEIGHT = 12.5f
        const val HANG = 2.1f
        const val SIZE_DP = 0.8f
        const val SPLASH = 1.1f
        const val POD = 3
        /** How far below the surface a dolphin's middle is as a leap starts and ends, dp. */
        const val DIP = 5f
        const val G_DROP = 55f
        /** The pod: where each starts (behind the line's left end), its rhythm, its size. */
        val START = floatArrayOf(-14f, -46f, -70f)
        val PHASE = floatArrayOf(0f, 0.55f, 0.25f)
        val K = floatArrayOf(1f, 0.92f, 0.72f)
    }
}
