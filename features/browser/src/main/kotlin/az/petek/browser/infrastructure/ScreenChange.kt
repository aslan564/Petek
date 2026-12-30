/*
 * Pətək — multi-agent AI test platform. https://github.com/aslan564/Petek
 * Copyright (c) 2026 Kodcraft. Author: Aslan Aslanov.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in
 * compliance with the License. You may obtain a copy of the License at https://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software distributed under the License is
 * distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and limitations under the License.
 */

package az.petek.browser.infrastructure

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs

/** A part of the shown page, in pixels. */
internal class Area(
    private val x: Double,
    private val y: Double,
    private val width: Double,
    private val height: Double,
) {
    fun covers(
        left: Int,
        top: Int,
    ) = left >= x - AROUND && left <= x + width + AROUND && top >= y - AROUND && top <= y + height + AROUND

    private companion object {
        /** The frame of the focus is drawn outside of a button. */
        const val AROUND = 8
    }
}

/** Whether the screen changed since two pictures of it were taken one after the other: what differs between those moves by itself. */
internal class ScreenChange(
    first: ByteArray,
    second: ByteArray,
) {
    private val before = read(second)
    private val moving =
        BooleanArray(before.width * before.height).also { marks ->
            forEachChange(read(first), before) { at ->
                marks[at] =
                    true
            }
        }

    /**
     * Whether [now] looks different anywhere but in what moves, in [own], the pressed button itself, whose colour under the
     * pointer and frame of the focus say nothing, and in [aside], the parts known to change now and then. A screen of which too
     * little is left to look at counts as different: nobody can tell.
     */
    fun differs(
        now: ByteArray,
        own: List<Area>,
        aside: List<Area> = emptyList(),
    ): Boolean {
        if (moving.count { it } > moving.size * MOST_MOVING) return true
        if (aside.isNotEmpty() && covered(aside) > MOST_ASIDE) return true
        val out = own + aside
        var changed = 0
        forEachChange(before, read(now)) { at ->
            if (!moving[at] && out.none { it.covers(at % before.width, at / before.width) }) changed++
        }
        return changed > FEW
    }

    /** The share of the screen [areas] take up, by a point in every so many. */
    private fun covered(areas: List<Area>): Double {
        val points = (0 until before.height step EVERY).flatMap { y -> (0 until before.width step EVERY).map { x -> x to y } }
        return points.count { (x, y) -> areas.any { it.covers(x, y) } }.toDouble() / points.size
    }

    private fun forEachChange(
        one: BufferedImage,
        other: BufferedImage,
        found: (Int) -> Unit,
    ) {
        val same = one.width == other.width && one.height == other.height
        for (y in 0 until before.height) {
            for (x in 0 until before.width) {
                if (!same || far(one.getRGB(x, y), other.getRGB(x, y))) found(y * before.width + x)
            }
        }
    }

    private fun far(
        one: Int,
        other: Int,
    ) = one != other && COLOURS.any { abs((one shr it and BYTE) - (other shr it and BYTE)) > SLIGHT }

    private companion object {
        const val MOST_MOVING = 0.2
        const val MOST_ASIDE = 0.7
        const val EVERY = 10
        const val SLIGHT = 12
        const val BYTE = 0xFF

        /** A pixel or two of a letter drawn anew is no change. */
        const val FEW = 20
        val COLOURS = listOf(0, 8, 16)

        fun read(png: ByteArray): BufferedImage =
            requireNotNull(ImageIO.read(ByteArrayInputStream(png))) {
                "the picture of the screen cannot be read"
            }
    }
}
