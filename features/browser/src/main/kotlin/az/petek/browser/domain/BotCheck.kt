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

/** So much of an answer is read: a bot check is a short page, and a site may answer with megabytes. */
private const val READ_AT_MOST = 64 * 1024

/** What stands in one of these is not shown on the page; a title is told apart from its text. */
private val NOT_SHOWN = setOf("script", "style")
private const val TITLE = "title"

/** Looks no further than any real tag is long, so a page of tags that never close is read in one go too. */
private val ASKS =
    Regex("<textarea\\b|<select\\b|<input\\b(?![^>]{0,1000}type=[\"']?(hidden|submit|button|checkbox))", RegexOption.IGNORE_CASE)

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
        val html = body.take(READ_AT_MOST)
        if (!html.trimStart().startsWith("<") || ASKS.containsMatchIn(html)) return false
        val (title, shown) = titleAndText(html)
        return isBotCheck(title, shown)
    }

/** The title of [html] and the text it shows, read from its start to its end once, whatever is left open in it. */
private fun titleAndText(html: String): Pair<String, String> {
    var title: String? = null
    val shown = StringBuilder()
    var at = 0

    /** Goes behind [mark]; to the end when there is none, as a browser does. */
    fun behind(
        mark: String,
        from: Int,
    ): Int = html.indexOf(mark, from).let { if (it < 0) html.length else it + mark.length }
    while (at < html.length) {
        val open = html.indexOf('<', at).let { if (it < 0) html.length else it }
        shown.append(html, at, open).append(' ')
        val next = html.getOrNull(open + 1)
        if (html.startsWith("<!--", open)) {
            at = behind("-->", open + "<!--".length)
        } else if (next == null || !(next.isLetter() || next in "/!?")) {
            // A sign in the text, such as "a < b".
            shown.append(html, open, minOf(open + 1, html.length))
            at = open + 1
        } else {
            at = behind(">", open)
            val name = html.substring(open + 1, at).takeWhile(Char::isLetterOrDigit).lowercase()
            if (name in NOT_SHOWN || name == TITLE) {
                val end = html.indexOf("</$name", at, ignoreCase = true).let { if (it < 0) html.length else it }
                if (name == TITLE && title == null) title = html.substring(at, end)
                at = end
            }
        }
    }
    return title.orEmpty() to shown.toString()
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
