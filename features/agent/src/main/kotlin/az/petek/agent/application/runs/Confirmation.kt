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

import az.petek.browser.domain.PageElement

/** The one button that says yes to a question about one thing, and to nothing wider. */
internal object Confirmation {
    private val PRESSED = setOf("button", "link", "clickable")
    private const val REMOVE = "delete|remove|take out|sil|çıxar|удалить|убрать|kaldır"
    private const val PLAIN_YES = "yes|ok|okay|bəli|да|evet"
    private const val MORE = "(?:,? [\\p{L}]+){0,3}[^\\p{L}]*"
    private val YES =
        Regex("[^\\p{L}]*(?:$PLAIN_YES|confirm|continue|$REMOVE|təsdiqlə|подтвердить|onayla)$MORE", RegexOption.IGNORE_CASE)
    private val REMOVES = Regex("[^\\p{L}]*(?:(?:$PLAIN_YES),? )?(?:$REMOVE)$MORE", RegexOption.IGNORE_CASE)
    private val ONLY_YES = Regex("[^\\p{L}]*(?:$PLAIN_YES)[^\\p{L}]*", RegexOption.IGNORE_CASE)
    private val ONLY_CONFIRM = Regex("[^\\p{L}]*(?:confirm|təsdiqlə|подтвердить|onayla)[^\\p{L}]*", RegexOption.IGNORE_CASE)

    /** Words of more than the one thing that was meant. */
    private val WIDER =
        Regex(
            "(?<!\\p{L})(all|every\\p{L}*|entire|whole|account|project|repository|workspace|organi[sz]ation|team|site|" +
                "ham[ıi]s\\p{L}*|bütün|hesab\\p{L}*|layihə\\p{L}*|все\\p{L}?|всё|весь|аккаунт|проект|hepsi\\p{L}*|tüm\\p{L}*" +
                ")(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val PAYS =
        Regex(
            "(?<!\\p{L})(pay|payments?|orders?|buy|purchase|checkout|" +
                "ödə\\p{L}*|sifariş\\p{L}*|alış\\p{L}*|al|оплат\\p{L}*|заказ\\p{L}*|покуп\\p{L}*|купить|öde\\p{L}*|sipariş\\p{L}*|satın" +
                ")(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )

    fun says(element: PageElement): Boolean =
        YES.matches(element.name.trim()) && narrow(element) && (REMOVES.matches(element.name.trim()) || !PAYS.containsMatchIn(element.name))

    /** The only one of [elements] that says yes; null when there is none, or a choice between several. */
    fun single(elements: List<PageElement>): PageElement? = elements.filter(::says).singleOrNull()

    /**
     * Whether [element] takes a thing out of a basket, where the button beside it may order: a word of removing or a mere yes.
     * A mere "Confirm" counts only where [asksOnly], in a window that came up now and names no money.
     */
    fun takesOut(
        element: PageElement,
        asksOnly: Boolean,
    ): Boolean {
        val name = element.name.trim()
        if (!narrow(element) || PAYS.containsMatchIn(name)) return false
        return REMOVES.matches(name) || ONLY_YES.matches(name) || (asksOnly && ONLY_CONFIRM.matches(name))
    }

    /** Whether [name] speaks of one thing: neither of all of them, nor of what holds others, nor of a number of them. */
    fun isNarrow(name: String): Boolean = name.none(Char::isDigit) && !WIDER.containsMatchIn(name)

    /** No button with a sum or a count on it is about the one thing. */
    private fun narrow(element: PageElement): Boolean = element.role in PRESSED && element.enabled && isNarrow(element.name)

    /**
     * The buttons of [after] that were surely not in [before]. Both lists stand in the order of the page: what is the same at
     * their beginning and at their end was there. Where equal names leave it open which one is new, none of them is.
     */
    fun fresh(
        before: List<PageElement>,
        after: List<PageElement>,
    ): List<PageElement> {
        fun key(element: PageElement) = element.name to element.inDialog
        val old = before.filter { it.role in PRESSED }.map(::key)
        val all = after.filter { it.role in PRESSED }
        val now = all.map(::key)
        val same = minOf(old.size, now.size)
        val head = (0 until same).takeWhile { old[it] == now[it] }.size
        val tail = (1..same).takeWhile { old[old.size - it] == now[now.size - it] }.size
        return all.filterIndexed { at, button ->
            at >= head && at < now.size - tail && now.count { it == key(button) } > old.count { it == key(button) }
        }
    }
}
