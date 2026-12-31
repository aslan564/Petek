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

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class RepeatedTextTest {
    private val help = "Send us usage data that names nobody, so that we can improve."

    @Test
    fun `a sentence written twice, one under the other, is told`() {
        RepeatedText.problem("Settings\n$help\n\n$help\nSave").shouldNotBeNull() shouldContain "Send us usage data"
    }

    @Test
    fun `short lines, things that are alike, a text elsewhere on the page and texts of a run are not`() {
        val fine =
            listOf(
                "Edit\nEdit\nDelete",
                "$help\n$help\n$help",
                "$help\nSave\n$help",
                "Pətək bcdfghjk birinci mətn çox uzun bir cümlə zbcdfghjk\n".repeat(2),
                "loremipsumdolorsitametconsecteturadipiscingelit\n".repeat(2),
            )
        for (text in fine) RepeatedText.problem(text).shouldBeNull()
    }
}
