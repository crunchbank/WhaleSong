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

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.oxycblt.auxio.whale.sightings.BreachRoutine
import org.oxycblt.auxio.whale.sightings.DEG
import org.oxycblt.auxio.whale.sightings.Humpback
import org.oxycblt.auxio.whale.sightings.Ink
import org.oxycblt.auxio.whale.sightings.Stage
import org.oxycblt.auxio.whale.sightings.lerp
import org.oxycblt.auxio.whale.sightings.smoother

/**
 * The lock screen pictures: humpbacks mid-breach and dolphins mid-leap, at sea under a sky for the
 * time of day, one still per song. The humpbacks are the Now Playing breach frozen at chosen
 * moments; the dolphins are drawn here. Designed in art/lockscreen-whales-mockup.html, whose
 * dolphin numbers are kept as they are: the dolphin scenes are drawn in the mockup's units and
 * scaled up to these about the waterline.
 *
 * Not thread-safe: one renderer per drawing thread.
 */
internal class LockscreenScene : Stage {
    private val rt = BreachRoutine()
    private val ink = Ink()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val above = Path()
    private val seaPath = Path()
    private val xs = FloatArray(SAMPLES)
    private val ys = FloatArray(SAMPLES)
    /** The dolphins being drawn, or null for a humpback: it decides what the water does. */
    private var pod: Pod? = null

    override fun surface(x: Float): Float {
        val p = pod ?: return breachSurface(x)
        // A gentle swell, raised a little where each dolphin breaks the surface.
        var h = 0.45f * sin(x * 0.12f + 0.6f) + 0.25f * sin(x * 0.31f + 2.1f)
        for (d in p.dolphins) {
            if (d.s < 0.35f) h += 1.2f * d.k * gauss(x - d.xA - 3f)
            if (d.s > 0.8f) h += 1.0f * d.k * gauss(x - d.xB + 2f)
        }
        return WATER - h
    }

    private fun gauss(d: Float) = exp(-(d * d) / 30f)

    private fun breachSurface(x: Float): Float {
        val calm = rt.calm(x)
        return rt.water - (rt.mound(x) + rt.sea.height(x) * (1f - 0.85f * calm) + 0.5f * calm)
    }

    /** Draws picture [index] of the library (any int: it wraps) into [w] px wide, under [sky]. */
    fun draw(c: Canvas, w: Int, index: Int, sky: Sky) {
        val scene = LIBRARY[Math.floorMod(index, LIBRARY.size)]
        // A humpback is framed on where it is at that moment; the dolphins are placed in the view.
        val viewX = if (scene is Hump) rt.centreX(scene.at(rt)) - VIEW_W * scene.place else 0f
        val k = w / VIEW_W
        c.save()
        c.scale(k, k)
        c.translate(-viewX, -VIEW_Y)
        val x0 = viewX - 2f
        val x1 = viewX + VIEW_W + 2f
        val top = VIEW_Y - 2f
        val bottom = VIEW_Y + VIEW_H + 2f

        // The sky, and the moon or a low sun a third of the way across, above the player's title.
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, top, 0f, WATER, sky.sky0, sky.sky1, Shader.TileMode.CLAMP)
        c.drawRect(x0, top, x1, bottom, paint)
        paint.shader = null
        val cx = viewX + VIEW_W / 3f
        if (sky.night > 0.01f) {
            paint.color = MOON
            paint.alpha = (230 * sky.night).toInt()
            c.drawCircle(cx, VIEW_Y + VIEW_H * 0.2f, 6.9f, paint)
        }
        if (sky.dusk > 0.01f) {
            paint.color = SUN
            paint.alpha = (230 * sky.dusk).toInt()
            c.drawCircle(cx, VIEW_Y + VIEW_H * 0.22f, 8.75f, paint)
        }
        paint.alpha = 255

        ink.track = sky.whale
        ink.bg = sky.sky1
        ink.flip = sky.flip
        ink.far = sky.far
        ink.calf = sky.flip
        ink.line = sky.line
        ink.spray = sky.spray
        ink.foam = sky.foam
        ink.alpha = 1f

        when (scene) {
            is Hump -> humpback(c, scene, x0, x1, top, bottom, sky)
            is Pod -> {
                // In the mockup's units: scaled up about the waterline.
                c.save()
                c.translate(0f, WATER)
                c.scale(U, U)
                c.translate(0f, -WATER)
                val un = { y: Float -> WATER + (y - WATER) / U }
                dolphins(c, scene, x0 / U, x1 / U, un(top), un(bottom), sky)
                c.restore()
            }
        }
        c.restore()
    }

    private fun sample(x0: Float, x1: Float) {
        for (i in 0 until SAMPLES) {
            xs[i] = lerp(x0, x1, i / (SAMPLES - 1f))
            ys[i] = surface(xs[i])
        }
    }

    private inline fun aboveWater(c: Canvas, x0: Float, x1: Float, top: Float, block: () -> Unit) {
        above.reset()
        above.moveTo(x0, top)
        for (i in 0 until SAMPLES) above.lineTo(xs[i], ys[i] + 0.3f)
        above.lineTo(x1, top)
        above.close()
        c.save()
        c.clipPath(above)
        block()
        c.restore()
    }

    /** The sea, down to the bottom of the picture, with a faint bright line along its surface. */
    private fun sea(c: Canvas, x0: Float, x1: Float, bottom: Float, sky: Sky) {
        seaPath.reset()
        seaPath.moveTo(x0, bottom)
        for (i in 0 until SAMPLES) seaPath.lineTo(xs[i], ys[i])
        seaPath.lineTo(x1, bottom)
        seaPath.close()
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.shader =
            LinearGradient(0f, WATER - 2f, 0f, bottom, sky.sea0, sky.sea1, Shader.TileMode.CLAMP)
        c.drawPath(seaPath, paint)
        paint.shader = null
        seaPath.reset()
        for (i in 0 until SAMPLES) {
            if (i == 0) seaPath.moveTo(xs[i], ys[i]) else seaPath.lineTo(xs[i], ys[i])
        }
        c.drawPath(seaPath, ink.stroke(paint, sky.foam, 0.5f, 0.35f))
    }

    // --- Humpbacks -------------------------------------------------------------------------------

    private fun humpback(
        c: Canvas,
        scene: Hump,
        x0: Float,
        x1: Float,
        top: Float,
        bottom: Float,
        sky: Sky,
    ) {
        pod = null
        val t = scene.at(rt)
        rt.prepare(t)
        rt.sea.prepare(t)
        sample(x0, x1)
        rt.behind(c, t, this, ink, paint)
        aboveWater(c, x0, x1, top) {
            scene.calf?.let { calf ->
                // The calf breaches alongside, smaller, in the paler colour of something further
                // off: the same breach at its own moment, scaled down about the waterline.
                val tc = calf.at(rt)
                rt.prepare(tc)
                val from = rt.centreX(tc)
                val to = rt.centreX(t) + calf.dx
                c.save()
                c.translate(to, WATER)
                c.scale(calf.size, calf.size)
                c.translate(-from, -WATER)
                val track = ink.track
                ink.track = Ink.mix(track, ink.far, 0.55f)
                rt.whales(c, tc, this, ink, paint)
                ink.track = track
                c.restore()
                rt.prepare(t)
            }
            rt.whales(c, t, this, ink, paint)
        }
        sea(c, x0, x1, bottom, sky)
        rt.front(c, t, this, ink, paint)
    }

    // --- Dolphins --------------------------------------------------------------------------------

    private val bentPaths = HashMap<Long, Path>()

    /**
     * Dolphin shape [which] bent smoothly along its path: every point behind [D_BEND] turned about
     * it, by an angle that grows towards the flukes. Cached by the bend, to the nearest degree.
     */
    private fun bent(which: Int, bend: Float): Path {
        val deg = bend.roundToInt()
        return bentPaths.getOrPut(which.toLong() * 1000 + deg) {
            val a = deg / DEG
            Humpback.svgPath(if (which == 0) DOLPHIN_D else BELLY_D) { p ->
                val x = p[0]
                val y = p[1]
                if (x < D_BEND) {
                    val th = a * min(1f, (D_BEND - x) / 20f)
                    val dx = x - D_BEND
                    p[0] = D_BEND + dx * cos(th) - y * sin(th)
                    p[1] = dx * sin(th) + y * cos(th)
                }
            }
        }
    }

    private val flipper by lazy { Humpback.svgPath(FLIPPER_D) }
    private val mouth by lazy { Humpback.svgPath(MOUTH_D) }

    private fun dolphins(
        c: Canvas,
        p: Pod,
        x0: Float,
        x1: Float,
        top: Float,
        bottom: Float,
        sky: Sky,
    ) {
        pod = p
        sample(x0, x1)
        val order = p.dolphins.sortedBy { if (it.far) 0 else 1 }
        aboveWater(c, x0, x1, top) { for (d in order) dolphin(c, d) }
        sea(c, x0, x1, bottom, sky)
        val r = Random(p.seed)
        for (d in order) spray(c, d, r)
        pod = null
    }

    /**
     * A dolphin on its leap: out of the water at xA, back in at xB, h above the water at the top, s
     * of the way along. It lies along its path, its tail drooping over the top. Dark above, pale
     * below; one further off is paler all over.
     */
    private fun dolphin(c: Canvas, d: Dolphin) {
        val span = d.xB - d.xA
        val x = d.xA + span * d.s
        val y = WATER - 4f * d.h * d.s * (1f - d.s)
        val dy = -4f * d.h * (1f - 2f * d.s) / span
        val angle = atan2(dy, 1f) * DEG
        val bend = -14f * sin(PI.toFloat() * d.s)
        val body = Ink.mix(ink.track, ink.far, if (d.far) 0.6f else 0.3f)
        val belly = Ink.mix(ink.flip, ink.far, if (d.far) 0.5f else 0.2f)
        val shape = bent(0, bend)
        c.save()
        c.translate(x, y)
        c.rotate(angle)
        c.scale(d.k, d.k)
        c.drawPath(shape, ink.stroke(paint, ink.bg, 1.4f / d.k))
        c.drawPath(shape, ink.fill(paint, body))
        c.save()
        c.clipPath(shape)
        c.drawPath(bent(1, bend), ink.fill(paint, belly))
        c.restore()
        c.drawPath(flipper, ink.fill(paint, body))
        c.drawPath(flipper, ink.stroke(paint, ink.bg, 0.35f))
        c.drawPath(mouth, ink.stroke(paint, ink.line, 0.4f, 0.6f))
        c.drawCircle(13.7f, -0.5f, 0.42f, ink.fill(paint, ink.line))
        c.restore()
    }

    /**
     * Water streaming off a dolphin: drips along the arc behind it, a fading ring of foam where it
     * came out, and a burst of spray where it is breaking the surface, coming out or going in.
     */
    private fun spray(c: Canvas, d: Dolphin, r: Random) {
        val span = d.xB - d.xA
        repeat(14) {
            val s = d.s - 0.04f - r.nextFloat() * 0.3f * min(1f, d.s / 0.3f)
            val jitter = r.nextFloat()
            val fall = r.nextFloat()
            val size = (0.3f + r.nextFloat() * 0.5f) * d.k
            if (s <= 0.02f) return@repeat
            val back = d.s - s
            val x = d.xA + span * s + (jitter - 0.5f) * 3f
            val y = WATER - 4f * d.h * s * (1f - s) + back * 30f * (0.5f + fall) + 2f
            if (y > WATER - 0.5f) return@repeat
            drop(c, x, y, size * 0.8f, size * 1.2f, 0.85f * (1f - back * 2f))
        }
        if (d.s >= 0.35f) {
            val rx = 8f * d.k
            c.drawOval(
                d.xA + 3f - rx,
                WATER - 0.3f,
                d.xA + 3f + rx,
                WATER + 1.3f,
                ink.fill(paint, ink.foam, 0.45f * (1f - d.s)),
            )
        }
        if (d.s < 0.35f) burst(c, d, d.xA + 3f, 0.2f + d.s * 1.2f, r)
        if (d.s > 0.8f) burst(c, d, d.xB - 2f, 0.12f + (d.s - 0.8f) * 1.5f, r)
    }

    private fun burst(c: Canvas, d: Dolphin, x0: Float, age: Float, r: Random) {
        repeat(22) {
            val side = if (r.nextFloat() < 0.5f) -1f else 1f
            val a = age * (0.6f + r.nextFloat() * 0.6f)
            val vx = side * (3f + r.nextFloat() * 10f) * d.k
            val vy = (18f + r.nextFloat() * 22f) * d.k
            val off = side * r.nextFloat() * 4f
            val y = WATER - vy * a + 0.5f * G_DROP * a * a
            if (y > WATER) return@repeat
            drop(c, x0 + off + vx * a, y, 0.55f * d.k, 0.8f * d.k, 0.85f)
        }
        val rx = 7f * d.k
        c.drawOval(x0 - rx, WATER - 0.5f, x0 + rx, WATER + 1.3f, ink.fill(paint, ink.foam, 0.6f))
    }

    private fun drop(c: Canvas, x: Float, y: Float, rx: Float, ry: Float, alpha: Float) {
        if (alpha <= 0f) return
        c.drawOval(x - rx, y - ry, x + rx, y + ry, ink.fill(paint, ink.spray, alpha))
    }

    // --- The library -----------------------------------------------------------------------------

    private sealed class Picture

    /** A humpback breach at the moment [at], its middle [place] of the way across the picture. */
    private class Hump(val at: (BreachRoutine) -> Float, val place: Float, val calf: Calf? = null) :
        Picture()

    private class Calf(val dx: Float, val at: (BreachRoutine) -> Float, val size: Float)

    private class Dolphin(
        val xA: Float,
        val xB: Float,
        val h: Float,
        val s: Float,
        val k: Float,
        val far: Boolean = false,
    )

    private class Pod(val seed: Int, val dolphins: List<Dolphin>) : Picture()

    /** One sky, fixed for a picture: the player takes its colours from the picture. */
    class Sky(
        val sky0: Int,
        val sky1: Int,
        val sea0: Int,
        val sea1: Int,
        val whale: Int,
        val far: Int,
        val flip: Int,
        val line: Int,
        val spray: Int,
        val foam: Int,
        /** How much it is night (the moon shows) and dawn or dusk (a low sun shows), 0 to 1. */
        val night: Float = 0f,
        val dusk: Float = 0f,
    ) {
        companion object {
            private val NIGHT =
                Sky(
                    0xFF0B1230.toInt(),
                    0xFF25386A.toInt(),
                    0xFF1D3566.toInt(),
                    0xFF0A1530.toInt(),
                    0xFF61789F.toInt(),
                    0xFF93A9CF.toInt(),
                    0xFFEEF3FB.toInt(),
                    0xFF2A3A58.toInt(),
                    0xFFE9F0FF.toInt(),
                    0xFFF4F8FF.toInt(),
                    night = 1f,
                )
            private val DUSK =
                Sky(
                    0xFF1B2347.toInt(),
                    0xFFE0907A.toInt(),
                    0xFF3B5E8C.toInt(),
                    0xFF14284A.toInt(),
                    0xFF121A2A.toInt(),
                    0xFF6A7FA6.toInt(),
                    0xFFF1E6E6.toInt(),
                    0xFF05080E.toInt(),
                    0xFFFFF1EA.toInt(),
                    0xFFFFFFFF.toInt(),
                    dusk = 1f,
                )
            private val DAY =
                Sky(
                    0xFF5FA3D6.toInt(),
                    0xFFCFE6F5.toInt(),
                    0xFF2F6FAE.toInt(),
                    0xFF123D6B.toInt(),
                    0xFF1A2A3C.toInt(),
                    0xFF7D97B8.toInt(),
                    0xFFFFFFFF.toInt(),
                    0xFF0A121C.toInt(),
                    0xFFFFFFFF.toInt(),
                    0xFFFFFFFF.toInt(),
                )

            /**
             * The sky by the clock, [hour] 0 to 24. Fixed hours rather than real sunrise and
             * sunset, which would need the phone's location. Night until 5, dawn to 8, day to 17,
             * dusk to 20, blending smoothly between them.
             */
            fun at(hour: Float): Sky {
                var i = 0
                while (KEYS[i + 1].first <= hour) i++
                val (h0, a) = KEYS[i]
                val (h1, b) = KEYS[i + 1]
                return mix(a, b, smoother((hour - h0) / (h1 - h0)))
            }

            private val KEYS =
                listOf(
                    0f to NIGHT,
                    5f to NIGHT,
                    6.5f to DUSK,
                    8f to DAY,
                    17f to DAY,
                    18.5f to DUSK,
                    20f to NIGHT,
                    24.01f to NIGHT,
                )

            private fun mix(a: Sky, b: Sky, k: Float) =
                Sky(
                    Ink.mix(a.sky0, b.sky0, k),
                    Ink.mix(a.sky1, b.sky1, k),
                    Ink.mix(a.sea0, b.sea0, k),
                    Ink.mix(a.sea1, b.sea1, k),
                    Ink.mix(a.whale, b.whale, k),
                    Ink.mix(a.far, b.far, k),
                    Ink.mix(a.flip, b.flip, k),
                    Ink.mix(a.line, b.line, k),
                    Ink.mix(a.spray, b.spray, k),
                    Ink.mix(a.foam, b.foam, k),
                    lerp(a.night, b.night, k),
                    lerp(a.dusk, b.dusk, k),
                )
        }
    }

    companion object {
        /**
         * The window's width in the breach's units: the mockup's 168, for whales a quarter bigger.
         */
        private const val VIEW_W = 210f
        /** The lock screen player card's width over its height. */
        const val ASPECT = 2.156f
        private const val VIEW_H = VIEW_W / ASPECT
        private const val WATER = 88f
        private const val VIEW_Y = WATER + 12.5f - VIEW_H
        /** The breach's units per mockup unit, for the dolphins. */
        private const val U = 1.25f
        private const val SAMPLES = 220
        private const val G_DROP = 55f
        private const val MOON = 0xFFF2EAD2.toInt()
        private const val SUN = 0xFFF7B38F.toInt()

        /**
         * A bottlenose, side-on, facing +x, about 45 units beak to fluke: short beak, rounded
         * melon, hooked dorsal fin, slim tail stock and swept flukes, the far lobe shorter.
         */
        private const val DOLPHIN_D =
            "M21.5,0.5 C20.8,-0.1 19,-0.25 17.4,-0.3 C16.2,-0.35 15.6,-1.1 14.8,-2 " +
                "C13.4,-3.4 9.5,-4.1 4,-4.1 C1.8,-4.6 -0.6,-6.8 -4.2,-8.6 Q-5.2,-9 -4.7,-8.2 " +
                "C-3.6,-6.6 -3.6,-5 -5.6,-3.7 C-10,-2.9 -14.5,-1.5 -18,-0.7 " +
                "C-19.6,-1.1 -21.8,-2.6 -24.6,-3.3 Q-23.4,-1.4 -22,-0.05 Q-23.3,1.5 -24.1,2.9 " +
                "C-21.6,2.2 -19.6,1.1 -18,0.7 C-14,1.5 -9,2.9 -3,3.7 C2,4.3 8,4.1 12,2.9 " +
                "C14.4,2.2 15.8,1.4 17.2,1.1 C18.9,0.9 20.8,1 21.5,0.5 Z"
        /** The pale underside, clipped to the body. */
        private const val BELLY_D =
            "M22,0.85 C19,1 16.5,1.3 14,1.4 C8,1.9 2,1.6 -4,2.2 C-9,2.6 -13,1.6 -17,0.75 " +
                "L-26,6 L-26,12 L22,12 Z"
        private const val MOUTH_D = "M21.1,0.8 Q18.4,1 16,0.55"
        private const val FLIPPER_D =
            "M11,2.6 C9.8,3.8 8.6,5.4 7.2,6.4 Q6.7,6.7 6.9,6.1 C7.6,4.9 8.3,3.7 8.9,2.9 Z"
        /** The dolphin bends behind here, more and more towards its tail. */
        private const val D_BEND = -4f

        // Every subject sits left of the middle: the Pixel's player puts an opaque pause button at
        // about 71% to 86% across, and its title (which the picture shows through) on the left.
        private val LIBRARY: List<Picture> =
            listOf(
                // Bursting out: nose to the sky, the sea falling off it.
                Hump({ it.cross + 0.32f }, 0.42f),
                // Near the top, flippers flung out like wings.
                Hump({ it.atTop - 0.1f }, 0.4f),
                // Twisting over: rolling onto its back, the pale belly showing.
                Hump({ lerp(it.atTop, it.land, 0.45f) }, 0.4f),
                // The crash: on its back, about to slam down, the spray starting.
                Hump({ it.land - 0.2f }, 0.4f),
                // Mother and calf, breaching side by side.
                Hump({ it.atTop - 0.25f }, 0.34f, Calf(50f, { it.cross + 0.3f }, 0.6f)),
                // A dolphin at the top of its leap, dripping.
                Pod(5, listOf(Dolphin(30f, 106f, 34f, 0.46f, 1.3f))),
                // Two in step.
                Pod(
                    9,
                    listOf(
                        Dolphin(26f, 100f, 32f, 0.5f, 1.2f),
                        Dolphin(58f, 124f, 24f, 0.36f, 0.9f, far = true),
                    ),
                ),
                // The pod: one going in, one at the top, one coming out.
                Pod(
                    13,
                    listOf(
                        Dolphin(6f, 64f, 24f, 0.84f, 0.9f, far = true),
                        Dolphin(40f, 104f, 32f, 0.5f, 1.1f),
                        Dolphin(96f, 156f, 26f, 0.17f, 1.0f),
                    ),
                ),
            )

        /** How many pictures there are. */
        val COUNT = LIBRARY.size
    }
}
