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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val QUIET_LOOKS = 2
private val STILL = 1.seconds

/**
 * Waits until a page that was just opened has drawn itself, and tells whether it shows anything. A page built in the
 * browser answers `load` with an empty shell or a bare menu, asks its API and draws the rest afterwards; read at once it
 * has no heading, no list and no form (2026-12-29), and one that says "Loading…" is not there yet either
 * ([PageSnapshot.saysLoading]), whether or not a call is open. The page is ready when none of its own calls is open twice in a row,
 * [poll] apart, and it shows an element or text. A page that keeps a call open for good (a long poll) is ready once it has
 * not changed for a second. A page that shows nothing is waited for at most [empty], any page at most [timeout].
 * [changed] is called when the page last became ready to read, so a caller can time the page without this wait.
 */
suspend fun BrowserSession.awaitDrawn(
    timeout: Duration = 4.seconds,
    poll: Duration = 100.milliseconds,
    empty: Duration = 1.seconds,
    changed: () -> Unit = {},
): Boolean {
    var waited = Duration.ZERO
    var quiet = 0
    var last: PageSnapshot? = null
    var still = Duration.ZERO
    while (true) {
        val calling = networkObservation().pendingCalls > 0
        quiet = if (calling) 0 else quiet + 1
        if (quiet == 1) changed()
        if (calling || quiet >= QUIET_LOOKS) {
            val now = snapshot()
            val loading = now.saysLoading
            if (now.showsSomething && !calling && !loading) {
                if (last != null && !last.showsSomething) changed()
                return true
            }
            if (last != null && now.looksLike(last)) {
                still += poll
            } else {
                still = Duration.ZERO
                changed()
            }
            last = now
            if (now.showsSomething && !loading && still >= STILL) return true
            if (!now.showsSomething && !calling && waited >= empty) return false
        }
        if (waited >= timeout) return last?.showsSomething == true
        delay(poll)
        waited += poll
    }
}

/** A line of the page that says nothing but that the page is loading: "Loading…", "Yüklənir...". */
private val LOADING =
    setOf("loading", "please wait", "yüklənir", "yüklənilir", "gözləyin", "zəhmət olmasa gözləyin", "zəhmət olmasa, gözləyin") +
        setOf("идет загрузка", "загружается", "подождите", "пожалуйста подождите", "пожалуйста, подождите") +
        setOf("yükleniyor", "bekleyin", "bekleyiniz", "lütfen bekleyin", "lütfen bekleyiniz") +
        setOf("cargando", "un momento", "espere", "por favor espere") +
        setOf("lädt", "wird geladen", "bitte warten", "chargement", "chargement en cours", "veuillez patienter")

private const val LOADING_WORDS = 5

/** "Загрузка" is also an upload in a menu and "Laden" a shop, so they speak of loading with their dots only. */
private val LOADING_WITH_DOTS = setOf("загрузка", "laden")

/** Whether the page itself says that a part of it is still loading. */
val PageSnapshot.saysLoading: Boolean get() = visibleText.lineSequence().any(::saysLoading)

/** Whether the page shows nothing yet but that it is loading. */
val PageSnapshot.showsOnlyLoading: Boolean
    get() =
        elements.isEmpty() && saysLoading &&
            visibleText.lineSequence().all { it.isBlank() || it.trim() == title.trim() || saysLoading(it) }

/** "Loading…", and with dots after it also what is loaded: "Loading products…". */
private fun saysLoading(line: String): Boolean {
    // In capitals of a page in Azerbaijani: "YÜKLƏNİR", whose "İ" gets a second dot in lower case.
    val text =
        line
            .trim()
            .trimStart { !it.isLetterOrDigit() }
            .lowercase()
            .replace("i\u0307", "i")
            .replace('ё', 'е')
    val said = text.trimEnd { !it.isLetterOrDigit() }
    if (said in LOADING) return true
    val dotted = text.replace(" ", "")
    val withDots =
        LOADING_WITH_DOTS.any {
            (dotted.startsWith("$it..") || dotted.startsWith("$it…")) &&
                text.count(Char::isLetter) == it.length
        }
    if (withDots && text.none(Char::isDigit)) return true
    val goesOn = text.endsWith("…") || text.endsWith("...")
    return goesOn && said.split(' ').size <= LOADING_WORDS && LOADING.any { said.startsWith("$it ") }
}

private val PageSnapshot.showsSomething: Boolean get() = elements.isNotEmpty() || visibleText.isNotBlank()

private fun PageSnapshot.looksLike(other: PageSnapshot): Boolean = visibleText == other.visibleText && elements.size == other.elements.size
