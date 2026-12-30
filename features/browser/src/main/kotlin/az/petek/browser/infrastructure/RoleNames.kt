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

/**
 * Lets a role selector (`role=button[name="Add to cart"]`) find the element a person would call by that name.
 *
 * Playwright compares the whole accessible name letter by letter, and that name differs from what the page shows (and so
 * from what the explorer, the AI or a scenario's author wrote) in two ways nobody sees: an icon font's character stands
 * before or after the words, and a style shows `Add to cart` as `ADD TO CART`. Both are allowed for here; the words
 * themselves must still be the same, all of them and nothing more.
 */
internal object RoleNames {
    private val BY_NAME = Regex("""^role=([a-z]+)\[name="((?:[^"\\]|\\.)*)"]$""")
    private val ICON = Regex("[\\uE000-\\uF8FF]")
    private val BLANKS = Regex("[\\s\\uE000-\\uF8FF]+")
    private const val IGNORED = "[\\s\\uE000-\\uF8FF]"
    private const val DOTTED = "iıİI"

    /** [selector] as given to the browser; any selector but a role with a plain name stays as it is. */
    fun tolerant(selector: String): String {
        val (role, written) = BY_NAME.find(selector)?.destructured ?: return selector
        val words = unescape(written).replace(ICON, " ").split(BLANKS).filter { it.isNotEmpty() }
        if (words.none { word -> word.any(Char::isLetterOrDigit) }) return selector
        val name = words.joinToString("$IGNORED+") { word -> word.map(::pattern).joinToString("") }
        return "role=$role[name=/^$IGNORED*$name$IGNORED*$/i]"
    }

    /** One character of a name: a letter matches in both cases, the Azerbaijani and Turkish i's too (`İ` is no case of `i` to a browser). */
    private fun pattern(char: Char): String =
        when {
            char in DOTTED -> "[$DOTTED]"
            char.isLetterOrDigit() -> char.toString()
            else -> "\\u%04x".format(char.code)
        }

    private fun unescape(value: String): String = value.replace("\\\"", "\"").replace("\\\\", "\\")
}
