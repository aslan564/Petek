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

import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val SHORT_TEXT = 600
private const val FEW_ELEMENTS = 8

private val BLANKS = Regex("\\s+")
private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val NOT_SHOWN = Regex("<(script|style)\\b.*?</\\1>|<!--.*?-->", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val TAG = Regex("<[^>]+>")
private val ASKS = Regex("<textarea\\b|<select\\b|<input\\b(?![^>]*type=[\"']?(hidden|submit|button|checkbox))", RegexOption.IGNORE_CASE)

/** Where a visitor types: a bot check asks for nothing to be typed, a login page that mentions one does. */
private val TYPED_INTO = setOf("textbox", "searchbox", "combobox", "spinbutton")

/** What only a bot check says, in the words of [plain]. */
private val PHRASES =
    listOf(
        "your request is being verified",
        "checking your browser before accessing",
        "verify you are human",
        "verify that you are human",
        "verifying you are human",
        "checking if the site connection is secure",
        "needs to review the security of your connection",
        "performing security verification",
        "enable javascript and cookies to continue",
        "insan olduğunuzu təsdiq",
        "insan olduğunuzu doğrula",
        "подтвердите, что вы человек",
        "проверяем, что вы человек",
    ).map(::plain)

/** Said by many pages while they load; as the title of a page it is a bot check's. */
private const val WAITING_TITLE = "just a moment"

/**
 * Whether the page is the check a site's guard puts before the site ("Checking your browser before accessing…") and not a
 * page of the site. Judged conservatively: the page is short, asks for nothing to be typed and says one of the phrases such
 * checks use, so an article about bot checks or a sign-in form with "Verify you are human" on it is not one.
 */
val PageSnapshot.isBotCheck: Boolean
    get() = elements.size <= FEW_ELEMENTS && elements.none { it.role in TYPED_INTO } && isBotCheck(title, visibleText)

/** [isBotCheck][PageSnapshot.isBotCheck] of a page that was only asked for, by the text of its HTML. */
val HttpProbeResult.isBotCheck: Boolean
    get() {
        if (!body.trimStart().startsWith("<") || ASKS.containsMatchIn(body)) return false
        val title =
            TITLE
                .find(body)
                ?.groupValues
                ?.get(1)
                .orEmpty()
        val shown = body.replace(TITLE, " ").replace(NOT_SHOWN, " ").replace(TAG, " ")
        return isBotCheck(title, shown)
    }

/**
 * Whether the page is a bot check that does not pass by itself within [timeout]. A real browser is let through most checks
 * after a few seconds; nothing here presses, answers or goes around one, it only waits. False at once on any other page.
 */
suspend fun BrowserSession.staysOnBotCheck(
    timeout: Duration = 20.seconds,
    poll: Duration = 1.seconds,
): Boolean {
    var waited = Duration.ZERO
    while (snapshot().isBotCheck) {
        if (waited >= timeout) return true
        delay(poll)
        waited += poll
    }
    return false
}

private fun isBotCheck(
    title: String,
    text: String,
): Boolean {
    val shown = plain(text)
    val named = plain(title)
    if (shown.length > SHORT_TEXT) return false
    return PHRASES.any { it in shown || it in named } || named.trim('.', '…', ' ') == WAITING_TITLE
}

/** Lower case, single blanks, and one kind of i: a page in Azerbaijani capitals writes "İNSAN". */
private fun plain(text: String): String =
    text
        .lowercase()
        .replace("i\u0307", "i")
        .replace('ı', 'i')
        .replace(BLANKS, " ")
        .trim()
