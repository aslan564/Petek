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

import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.PageElement
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** [element] by the number it has now: every look at the page numbers its elements anew. Null when it is gone, or not the only one like it. */
internal suspend fun BrowserSession.again(
    element: PageElement,
    value: String? = element.value,
): PageElement? =
    snapshot().elements.singleOrNull {
        it.role == element.role && it.name == element.name && it.inDialog == element.inDialog &&
            it.value.orEmpty().trim() == value.orEmpty().trim()
    }

/** What the buttons of the form around [field] say; empty when it stands in none. [field] is of the last look at the page. */
internal suspend fun BrowserSession.submits(field: PageElement): List<String> {
    val buttons = "form:has([data-petek-ref=\"${field.ref}\"]) >> :is(button, input[type=submit])"
    val said = mutableListOf<String>()
    while (said.size < MOST_BUTTONS && isSelectorVisible("$buttons >> nth=${said.size}")) {
        val one = "$buttons >> nth=${said.size}"
        said += "${readText(one).orEmpty()} ${readAttribute(one, "value").orEmpty()}".trim()
    }
    return said
}

/** The words by which the page says that something is wrong, and how often it says each. */
internal suspend fun BrowserSession.refusals(): Map<String, Int> = refusalsIn(snapshot().visibleText)

internal fun refusalsIn(text: String): Map<String, Int> =
    (SiteWords.REFUSAL.findAll(text) + FAILED.findAll(text))
        .groupingBy { it.value.lowercase() }
        .eachCount()

/** A question of the page, whose text was [before] without it and [open] with it. "This cannot be undone" in it refuses nothing. */
internal class PageQuestion(
    private val before: String,
    open: String,
) {
    private val warnings =
        open
            .split(SENTENCES)
            .map { it.trim() }
            .filter { refusalsIn(it).isNotEmpty() && open.timesOf(it) > before.timesOf(it) }

    /** [text] without what the question says, as long as that stands there besides what the page said before. */
    fun leftOutOf(text: String): String =
        warnings.fold(text) { rest, warning ->
            if (rest.timesOf(warning) > before.timesOf(warning)) rest.replaceFirst(warning, " ") else rest
        }

    private fun String.timesOf(part: String) = split(part).size - 1
}

/** Whether the page marks something as wrong now, or says so more often than [before], apart from what it [asked]. */
internal suspend fun BrowserSession.saysWrong(
    before: Map<String, Int>,
    asked: PageQuestion? = null,
): Boolean {
    if (isSelectorVisible(REFUSED)) return true
    val text = snapshot().visibleText
    return refusalsIn(asked?.leftOutOf(text) ?: text).any { (word, times) -> times > (before[word] ?: 0) }
}

/** Whether the page tells soon that something is wrong, or marks it, beyond what it said [before]. */
internal suspend fun BrowserSession.isRefused(before: Map<String, Int>): Boolean {
    repeat(SAID_LOOKS) {
        if (saysWrong(before)) return true
        delay(SAID_GAP)
    }
    return false
}

/** The page, or the browser itself, marks what stands there as wrong. */
internal const val REFUSED = ":is([aria-invalid=\"true\"], input:invalid:focus, textarea:invalid:focus)"

private val SENTENCES = Regex("[.!?…\\n]+")
private val FAILED =
    BuildWords.word(
        "went wrong|try again|unable to|could ?n[o'’]t|alınmadı|yenidən cəhd\\p{L}*|не удалось|попробуйте|не получилось|tekrar dene\\p{L}*|olmadı",
    )
private const val MOST_BUTTONS = 10
private const val SAID_LOOKS = 5
private val SAID_GAP = 300.milliseconds
