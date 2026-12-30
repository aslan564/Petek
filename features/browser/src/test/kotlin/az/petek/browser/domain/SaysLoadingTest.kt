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

package az.petek.browser.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class SaysLoadingTest {
    private fun says(text: String) = PageSnapshot("https://site.test/", "", emptyList(), text).saysLoading

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Loading…", "Yüklənir...", "YÜKLƏNİR", "Загрузка…", "Подождите...", "Yükleniyor…",
            "Please wait…", "Menu\n Loading...\nHelp",
        ],
    )
    fun `a line that says nothing else is a page still loading`(text: String) {
        says(text) shouldBe true
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["Loading dock schedule", "Loading: 3 trucks", "Загрузка документов", "Yüklənir və boşaldılır", "", "Unloading"],
    )
    fun `a page that speaks of loading is not`(text: String) {
        says(text) shouldBe false
    }
}
