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

package az.petek.agent.application.runs

import az.petek.browser.domain.FormField
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** How long a text must be, when the site says so. */
class LeastLengthTest {
    @Test
    fun `the least length is read in every language under test, the most is not`() {
        mapOf(
            "Message must be minimal 50 characters" to 50,
            "Please write at least 20 characters." to 20,
            "Must be 8 characters or longer" to 8,
            "Mətn ən azı 30 simvol olmalıdır" to 30,
            "Не менее 25 символов" to 25,
            "En az 15 karakter giriniz" to 15,
            "At most 100 characters" to null,
            "0 / 200 characters" to null,
            "5 minutes left" to null,
        ).filter { (said, least) -> LeastLength.saidIn(listOf("Order", said)) != least } shouldBe emptyMap()
    }

    @Test
    fun `only the long text grows, and a plain one where there is no other`() {
        val title = FormField("#title", "text", "Title", optional = false)
        val message = FormField("#message", "textarea", "Message", optional = false)
        val values = mapOf("#title" to "Tea", "#message" to "Tea", "#mail" to "a@b.test")

        val long = LeastLength.lengthened(listOf(title, message), values, "Tea", least = 60)
        long.mapValues { it.value.length } shouldBe mapOf("#title" to 3, "#message" to 60, "#mail" to 8)
        LeastLength.lengthened(listOf(title), values, "Tea", least = 10).getValue("#title").length shouldBe 10
    }
}
