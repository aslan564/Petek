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

class LeakedTextTest {
    @Test
    fun `a program's word where a value belongs is told with its line`() {
        LeakedText.problem("Requests\n2 Door stuck Room undefined Open")!! shouldContain "\"2 Door stuck Room undefined Open\""
        for (line in listOf("Total: NaN AZN", "Hello, undefined!", "Owner: [object Object]", "Dear {{user.name}}", "undefined")) {
            LeakedText.problem("Shop\n$line").shouldNotBeNull()
        }
    }

    @Test
    fun `an ordinary text, a word of a sentence and a page about programming are not judged`() {
        val fine =
            listOf(
                "Shop\nTotal: 10 AZN",
                "The deadline is undefined and will be told later",
                "Nan bread, 2 AZN",
                "undefined_name",
                "A JavaScript course\nThe result is undefined",
            )
        for (text in fine) LeakedText.problem(text).shouldBeNull()
    }

    @Test
    fun `a sign shown as its code is told, and the sign itself is not`() {
        LeakedText.problem("Orders\nTea &amp; sugar")!! shouldContain "the code of a sign instead of the sign: \"Tea &amp; sugar\""
        LeakedText.problem("Orders\nTea & sugar; R&D").shouldBeNull()
        LeakedText.problem("How to write HTML in JavaScript\nWrite &amp; for an ampersand").shouldBeNull()
    }
}
