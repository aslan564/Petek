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

package az.petek.app.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.LoggingEvent
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

class MaskedMessageConverterTest {
    @Test
    fun `a link token in a log line is masked, the rest of the line kept`() {
        val context = LoggerContext()
        val event =
            LoggingEvent(
                "test",
                context.getLogger("az.petek.test"),
                Level.INFO,
                "task 'fail-step' failed: the link {} shows no form",
                null,
                arrayOf("http://site.test/reset?token=Zx9aB7cD3eF5"),
            )

        MaskedMessageConverter().convert(event) shouldBe "task 'fail-step' failed: the link http://site.test/reset?token=*** shows no form"
    }

    @Test
    fun `both log outputs print the masked message, never the raw one`() {
        val config = javaClass.getResource("/logback.xml")!!.readText()

        config shouldContain "class=\"az.petek.app.logging.MaskedMessageConverter\""
        config.lines().filter { "<pattern>" in it }.forEach { line ->
            line shouldContain "%maskedMsg"
            line shouldNotContain "%msg"
        }
    }
}
