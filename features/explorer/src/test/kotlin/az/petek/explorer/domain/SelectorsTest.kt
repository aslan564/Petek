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

package az.petek.explorer.domain

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SelectorsTest {
    @Test
    fun `an id made up anew at every drawing names nothing, one somebody wrote does`() {
        listOf(
            "mantine-viqcgvcy5",
            "mantine-d69eixx2p-target",
            ":r3:",
            "radix-:r1a:",
            "«r7»",
            "_r_3_",
            "radix-_r_1a_",
            "_r_1a_-form-item",
            "mui-1204",
            "ember412",
            "field-3f2504e0-4f89-11d3-9a0c-0305e82c3301",
            "input_x7k2m9qa",
        ).filter(Selectors::isLasting).shouldBeEmpty()
        listOf(
            "email",
            "address1",
            "user_name",
            "postalcode2",
            "_aria_auto_id_13",
            "ignore_stale_approvals",
            "mui-component-select-age",
            "september2026",
            "oauth2callback",
            "line1address",
            "line-12",
            "doReservation",
        ).filterNot(Selectors::isLasting).shouldBeEmpty()
    }

    @Test
    fun `the scripts of the browser know the same made-up ids`() {
        val kotlin = Selectors.MADE_UP.pattern
        for (script in listOf("form-fields.js", "list-facts.js")) {
            val text = checkNotNull(javaClass.getResource("/az/petek/browser/infrastructure/$script")).readText()
            val parts = Regex("MADE_UP = new RegExp\\(([^;]+)\\);").find(text)!!.groupValues[1]
            withClue(script) { Regex("'([^']*)'").findAll(parts).joinToString("") { it.groupValues[1] } shouldBe kotlin }
        }
    }
}
