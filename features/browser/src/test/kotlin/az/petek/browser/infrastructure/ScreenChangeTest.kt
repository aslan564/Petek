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

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class ScreenChangeTest {
    /** A white screen of a hundred by a hundred with black parts. */
    private fun screen(vararg parts: Rectangle): ByteArray {
        val image = BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB)
        val pen = image.createGraphics()
        pen.color = Color.WHITE
        pen.fillRect(0, 0, 100, 100)
        pen.color = Color.BLACK
        parts.forEach(pen::fill)
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private val part = Rectangle(60, 60, 20, 20)

    @Test
    fun `a new part is a change, but not in the button, in what moves or in what is set aside`() {
        val still = ScreenChange(screen(), screen())
        still.differs(screen(), emptyList()) shouldBe false
        still.differs(screen(part), emptyList()) shouldBe true
        still.differs(screen(part), listOf(Area(60.0, 60.0, 20.0, 20.0))) shouldBe false
        still.differs(screen(part), emptyList(), listOf(Area(55.0, 55.0, 30.0, 30.0))) shouldBe false
        ScreenChange(screen(part), screen()).differs(screen(part), emptyList()) shouldBe false
    }

    @Test
    fun `nobody can tell when most of the screen moves or is set aside`() {
        ScreenChange(screen(Rectangle(0, 0, 100, 40)), screen()).differs(screen(part), emptyList()) shouldBe null
        ScreenChange(screen(), screen()).differs(screen(part), emptyList(), listOf(Area(0.0, 0.0, 100.0, 90.0))) shouldBe null
    }
}
