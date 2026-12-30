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

package az.petek.explorer.application

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.awaitDrawn
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.FormClassifier
import az.petek.explorer.domain.FormModel
import az.petek.explorer.domain.Keywords
import az.petek.explorer.domain.LinkPolicy
import az.petek.explorer.domain.LooseForms
import az.petek.explorer.domain.PageHeuristics
import az.petek.explorer.domain.UrlPatterns
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.delay
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/**
 * Finds the forms a page shows only once a button is pressed ("Pay" in a row of bills, "New ticket"). The button is pressed
 * while the browser lets nothing out that could change the site ([BrowserSession.lookBehind]); one that wanted to write
 * is no such button, and what it showed is not learned. Buttons that delete, decide or sign out are never pressed, of
 * buttons with one name (a row's) the first is, and those whose name says that they open or start something come first.
 * A button that wrote nothing and brought nothing new to press only changes what the page shows ([Looked.onlyShow]).
 */
internal class OpenedForms(
    private val context: ExplorationContext,
    private val session: BrowserSession,
    private val role: String,
) {
    /** A form that shows up behind a button, with the page as it was then for the question about its rules. */
    class Opened(
        val page: CapturedPage,
        val forms: List<FormModel>,
    )

    /** What the looks behind a page's buttons found; [onlyShow] are the selectors of the buttons that change only what is shown. */
    class Looked(
        val opened: List<Opened>,
        val onlyShow: Set<String>,
    )

    private val onlyShow = LinkedHashSet<String>()

    /**
     * The forms behind the buttons of [page], shown at [url] with [known] forms; after the buttons that say they open
     * something, [changing] ones are looked at first. The session is left on an empty page.
     */
    suspend fun of(
        url: URI,
        page: CapturedPage,
        known: List<FormModel>,
        changing: Set<String>,
        selectorOf: (PageElement, CapturedPage) -> String?,
    ): Looked {
        onlyShow.clear()
        val seen = known.mapNotNull { it.submitSelector }.toMutableSet()
        val buttons =
            page.snapshot.elements
                .filter { it.enabled && it.name.isNotBlank() && mayOpen(it.name) }
                // A text that only reacts to a click is pressed when it says what it opens.
                .filter { it.role == "button" || (it.role in PageSnapshot.OWN_ROLES && Keywords.containsStem(it.name, OPENING)) }
                .distinctBy { it.name.trim().lowercase() }
                .mapNotNull { button -> selectorOf(button, page)?.let { button.name to it } }
                // A button called by a sign alone ("⇅") is pressed when it is known to change something.
                .filter { (name, selector) -> name.any(Char::isLetter) || (selector in changing && mayOpen(selector)) }
                .sortedBy { (name, selector) ->
                    when {
                        Keywords.containsStem(name, OPENING) -> 0
                        selector in changing -> 1
                        else -> 2
                    }
                }.filterNot { (_, selector) -> selector in seen || (context.lookedBehind[selector] ?: 0) >= SAME_BUTTON }
        val found = mutableListOf<Opened>()
        for ((name, button) in buttons.take(context.settings.maxLooksPerPage)) {
            if (context.lookedBehind.values.sum() >= context.settings.maxLooks || context.deadlinePassed()) break
            context.lookedBehind.merge(button, 1, Int::plus)
            val opened = behind(name, button, url, seen, page) ?: continue
            seen += opened.forms.mapNotNull { it.submitSelector }
            found += opened
        }
        return Looked(found, onlyShow.toSet())
    }

    private suspend fun behind(
        name: String,
        button: String,
        url: URI,
        seen: Set<String>,
        before: CapturedPage,
    ): Opened? {
        try {
            if (context.capture.load(session, url).botCheck) return null
            var stopped = emptyList<String>()
            val shown =
                try {
                    session.lookBehind(button)
                    // A dialog slides in, and may ask the site for what it shows.
                    delay(OPENS_WITHIN)
                    session.awaitDrawn(DRAWN_WITHIN)
                    context.capture.capture(session, role)
                } finally {
                    stopped = session.endLookBehind()
                }
            val at = runCatching { URI(shown.snapshot.url) }.getOrNull() ?: return null
            if (stopped.isNotEmpty() || !context.origin.contains(at) || UrlPatterns.of(at) != UrlPatterns.of(url)) return null
            val forms =
                PageHeuristics
                    .inspect(shown.snapshot, shown.document, url)
                    .forms
                    .filter { it.submitSelector != null && it.submitSelector !in seen && it.fields.isNotEmpty() && it.kind !in LEFT_ALONE }
                    .map { it.copy(opener = button, evidence = shown.evidence) }
            if (forms.isEmpty() && !Keywords.containsStem("$name $button", SAVING) && shown.snapshot.dialogText.isBlank() &&
                !offersMore(shown, before)
            ) {
                onlyShow += button
            }
            return if (forms.isEmpty()) null else Opened(shown, forms)
        } catch (e: BrowserActionException) {
            logger.debug { "Nothing was seen behind $button on ${UrlPatterns.display(url)}: ${e.message}" }
            return null
        }
    }

    /** Whether the press brought a button or a field that was not there: what it starts may go on to write. */
    private fun offersMore(
        shown: CapturedPage,
        before: CapturedPage,
    ): Boolean {
        fun usable(page: CapturedPage) =
            page.snapshot.elements
                .filter { it.role != "link" }
                .map { it.role to it.name }
        return (usable(shown) - usable(before).toSet()).isNotEmpty()
    }

    /** "Español" or "EN": pressed, such a button leaves the rest of the site in another language. */
    private fun changesLanguage(name: String): Boolean = LooseForms.namesLanguage(name) || name.trim().uppercase() in LANGUAGE_CODES

    private fun mayOpen(name: String): Boolean =
        !changesLanguage(name) && !LinkPolicy.looksUnsafe(name) && !LinkPolicy.looksIrreversible(name) &&
            FormClassifier.buttonKind(name) !in DECIDING

    private companion object {
        /** A button of one name may stand on every page, or open another form on each. */
        const val SAME_BUTTON = 2
        val OPENS_WITHIN = 300.milliseconds
        val DRAWN_WITHIN = 3.seconds
        val LANGUAGE_CODES = setOf("AZ", "EN", "RU", "TR", "ES", "DE", "FR", "IT", "PT", "RO", "PL", "UA", "UK", "KA", "AR", "ZH", "JA")
        val DECIDING = setOf(ActionKind.DELETE, ActionKind.APPROVE, ActionKind.REJECT)

        /** A form's button may write nothing only because the form is still empty. */
        val SAVING =
            setOf("save", "submit", "apply", "confirm", "send", "update", "yadda", "saxla", "təsdiq", "göndər", "tətbiq") +
                setOf(
                    "сохранить",
                    "подтвердить",
                    "отправить",
                    "применить",
                    "salvează",
                    "confirmă",
                    "trimite",
                    "aplică",
                    "kaydet",
                    "onayla",
                    "gönder",
                    "uygula",
                    "güncelle",
                )
        val LEFT_ALONE = setOf(ActionKind.LOGIN, ActionKind.REGISTER, ActionKind.DELETE)
        val OPENING =
            setOf(
                "new",
                "add",
                "create",
                "edit",
                "open",
                "pay",
                "book",
                "reserve",
                "change",
                "write",
                "send",
                "invite",
                "transfer",
                "order",
                "yeni",
                "əlavə",
                "yarat",
                "redaktə",
                "dəyiş",
                "aç",
                "ödə",
                "göndər",
                "sifariş",
                "rezerv",
                "yaz",
                "новый",
                "добавить",
                "создать",
                "изменить",
                "оплатить",
                "открыть",
                "ekle",
                "oluştur",
                "düzenle",
                "değiştir",
                "gönder",
                "öde",
                "sipariş",
                "написать",
                "отправить",
                "заказать",
                "nou",
                "adaug",
                "plăti",
                "plătește",
                "plata",
                "achit",
                "edit",
                "modific",
                "rezerv",
                "neu",
                "hinzufügen",
                "bearbeiten",
                "nuevo",
                "agregar",
                "nouveau",
                "ajouter",
                "modifier",
                "düzenle",
                "ekle",
                "öde",
                "ödeme",
                "ödəniş",
                "payer",
                "pagar",
                "bezahlen",
                "оплата",
            )
    }
}
