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

package az.petek.ownership.infrastructure

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI

class RedirectsTest {
    private val secure = URI("https://portal.example/a/robots.txt")

    @Test
    fun `a redirect leads to a web address, relative ones included`() {
        secure.redirectedTo(" /b.txt ") shouldBe URI("https://portal.example/b.txt")
        URI("http://portal.example/a").redirectedTo("https://www.portal.example/a") shouldBe URI("https://www.portal.example/a")
        URI("http://portal.example/a").redirectedTo("/b") shouldBe URI("http://portal.example/b")
    }

    @Test
    fun `a redirect to nowhere, to another protocol or off an encrypted connection is not followed`() {
        listOf(null, "http://[", "file:///etc/passwd", "mailto:a@portal.example", "http://portal.example/b").forEach {
            secure.redirectedTo(it) shouldBe null
        }
    }
}
