/*
 * Copyright (c) 2026 Auxio Project
 * BreachScene.kt is part of Auxio.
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
import org.oxycblt.auxio.whale.sightings.BreachRoutine
import org.oxycblt.auxio.whale.sightings.Ink
import org.oxycblt.auxio.whale.sightings.Stage
import org.oxycblt.auxio.whale.sightings.lerp
import org.oxycblt.auxio.whale.sightings.smoother

/**
 * Draws the lock screen picture: the Now Playing breach, as tuned for the progress line, at sea
 * under a sky for the time of day. The routine works in its mockup's own units (calm water at y
 * 88); this frames a card-shaped window onto that, centred a little right of the action so the
 * player's title covers as little of it as possible. Designed in art/lockscreen-breach-mockup.html.
 *
 * Not thread-safe: one renderer per drawing thread.
 */
internal class BreachScene : Stage {
    private val rt = BreachRoutine()
    private val ink = Ink()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val above = Path()
    private val seaPath = Path()
    private val xs = FloatArray(SAMPLES)
    private val ys = FloatArray(SAMPLES)

    /** The scene-time span of one breach: from the run-up to the spray settling. */
    val from = rt.start + 0.2f
    val to = rt.land + 3.2f

    // The window onto the scene, in the routine's units.
    private val viewW = VIEW_W
    private val viewH = VIEW_W / ASPECT
    private val viewX: Float
    private val viewY = rt.water + 12.5f - viewH

    init {
        // The whale surfaces at x 44 and lands about vx × its flight time further on.
        val landX = 44f + rt.vx * (rt.land - rt.cross)
        viewX = (44f + landX) / 2f - viewW * 0.56f
    }

    override fun surface(x: Float): Float {
        val calm = rt.calm(x)
        return rt.water - (rt.mound(x) + rt.sea.height(x) * (1f - 0.85f * calm) + 0.5f * calm)
    }

    /** Draws the scene at time [t] (or calm water, before the run-up) into [w] × [h] px. */
    fun draw(c: Canvas, w: Int, h: Int, t: Float, sky: Sky) {
        val k = w / viewW
        c.save()
        c.scale(k, k)
        c.translate(-viewX, -viewY)
        val x0 = viewX - 2f
        val x1 = viewX + viewW + 2f
        val top = viewY - 2f
        val bottom = viewY + viewH + 2f

        // The sky, and the moon or a low sun a third of the way across, above the player's title.
        paint.style = Paint.Style.FILL
        paint.shader =
            LinearGradient(0f, top, 0f, rt.water, sky.sky0, sky.sky1, Shader.TileMode.CLAMP)
        c.drawRect(x0, top, x1, bottom, paint)
        paint.shader = null
        val cx = viewX + viewW / 3f
        if (sky.night > 0.01f) {
            paint.color = MOON
            paint.alpha = (230 * sky.night).toInt()
            c.drawCircle(cx, viewY + viewH * 0.2f, 6.9f, paint)
        }
        if (sky.dusk > 0.01f) {
            paint.color = SUN
            paint.alpha = (230 * sky.dusk).toInt()
            c.drawCircle(cx, viewY + viewH * 0.22f, 8.75f, paint)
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

        rt.prepare(t)
        rt.sea.prepare(t)
        for (i in 0 until SAMPLES) {
            xs[i] = lerp(x0, x1, i / (SAMPLES - 1f))
            ys[i] = surface(xs[i])
        }

        rt.behind(c, t, this, ink, paint)

        // The whale, only above the water.
        above.reset()
        above.moveTo(x0, top)
        for (i in 0 until SAMPLES) above.lineTo(xs[i], ys[i] + 0.3f)
        above.lineTo(x1, top)
        above.close()
        c.save()
        c.clipPath(above)
        rt.whales(c, t, this, ink, paint)
        c.restore()

        // The sea, down to the bottom of the picture, with a faint bright line along its surface.
        seaPath.reset()
        seaPath.moveTo(x0, bottom)
        for (i in 0 until SAMPLES) seaPath.lineTo(xs[i], ys[i])
        seaPath.lineTo(x1, bottom)
        seaPath.close()
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.shader =
            LinearGradient(0f, rt.water - 2f, 0f, bottom, sky.sea0, sky.sea1, Shader.TileMode.CLAMP)
        c.drawPath(seaPath, paint)
        paint.shader = null
        seaPath.reset()
        for (i in 0 until SAMPLES) {
            if (i == 0) seaPath.moveTo(xs[i], ys[i]) else seaPath.lineTo(xs[i], ys[i])
        }
        c.drawPath(seaPath, ink.stroke(paint, sky.foam, 0.5f, 0.35f))

        rt.front(c, t, this, ink, paint)
        c.restore()
    }

    /** One sky, fixed for a whole breach: the player takes its colours from the picture. */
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
                val keys = KEYS
                var i = 0
                while (keys[i + 1].first <= hour) i++
                val (h0, a) = keys[i]
                val (h1, b) = keys[i + 1]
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

    private companion object {
        /**
         * The window's width in the routine's units: the mockup's 168, for whales a quarter bigger.
         */
        const val VIEW_W = 210f
        /** The lock screen player card's width over its height. */
        const val ASPECT = 2.156f
        const val SAMPLES = 220
        const val MOON = 0xFFF2EAD2.toInt()
        const val SUN = 0xFFF7B38F.toInt()
    }
}
