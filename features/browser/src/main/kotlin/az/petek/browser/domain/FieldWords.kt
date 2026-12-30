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

/** Fields that take one kind of value only, by the words on them, and a value every site takes there. */
object FieldWords {
    /** "Yaşayış ünvanı" (home address) begins like an age and is none. */
    val AGE =
        Regex(
            "(?<!\\p{L})(?:age|yaş(?:ı|ınız|ınızı|ım|ınızı girin)?|возраст\\p{L}*|vârst\\p{L}*)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    val POST_CODE =
        Regex("(?<!\\p{L})zip(?!\\p{L})|postal|post ?code|poçt indeks|индекс|posta kodu", RegexOption.IGNORE_CASE)
    const val USUAL_AGE = "30"
    const val USUAL_POST_CODE = "10001"
}
