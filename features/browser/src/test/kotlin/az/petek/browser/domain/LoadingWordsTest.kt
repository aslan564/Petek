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

import io.kotest.matchers.collections.shouldBeEmpty
import org.junit.jupiter.api.Test

/** A page says in English, Azerbaijani, Russian or Turkish that it is still loading; a menu that names an upload does not. */
class LoadingWordsTest {
    private fun says(text: String) =
        PageSnapshot(url = "/x", title = "", elements = emptyList(), visibleText = "Menu\n$text\nHelp").saysLoading

    @Test
    fun `a line that says the page is loading is understood`() {
        listOf("Loading…", "Please wait", "Yüklənir...", "Zəhmət olmasa, gözləyin", "Загрузка...", "Загрузка…", "ЗАГРУЗКА…")
            .plus(
                listOf(
                    "Идёт загрузка",
                    "Загружается",
                    "Пожалуйста, подождите",
                    "Yükleniyor...",
                    "Lütfen bekleyin",
                    "⏳ Loading",
                    "Laden…",
                    "Laden ...",
                ),
            ).filterNot(::says)
            .shouldBeEmpty()
    }

    @Test
    fun `an upload in a menu and a line of other words are no loading`() {
        listOf(
            "Загрузка",
            "Laden",
            "LADEN",
            "Загрузка документов",
            "Файл Загрузка",
            "Загружается редко",
            "Loading dock",
            "Yüklənir faylı",
            "Подождите ответа",
        ).filter(::says)
            .shouldBeEmpty()
    }
}
