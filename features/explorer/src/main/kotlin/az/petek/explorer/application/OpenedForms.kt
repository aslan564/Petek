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
import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.FormParts
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.awaitDrawn
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.FormClassifier
import az.petek.explorer.domain.FormModel
import az.petek.explorer.domain.FormSteps
import az.petek.explorer.domain.Keywords
import az.petek.explorer.domain.LinkPolicy
import az.petek.explorer.domain.LinkVerdict
import az.petek.explorer.domain.LooseForms
import az.petek.explorer.domain.PageHeuristics
import az.petek.explorer.domain.UrlPatterns
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.delay
import java.net.URI
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/**
 * Finds the forms a page shows only once a button is pressed ("Pay" in a row of bills, "New ticket"). The button is pressed
 * while the browser lets nothing out that could change the site ([BrowserSession.lookBehind]); one that wanted to write
 * is no such button, and what it showed is not learned. Buttons that delete, decide or sign out are never pressed, of
 * buttons with one name (a row's) the first is, and those whose name says that they open or start something come first.
 * A button that wrote nothing and brought nothing new to press only changes what the page shows ([Looked.onlyShow]); one
 * that leads to another page of the site is a link in all but its markup ([Looked.ledTo]), as is the first card of a list.
 * A form in several parts is filled in to see the part behind it; what is typed leaves the browser as little as a press does.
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

    /**
     * What the looks behind a page's buttons found; [onlyShow] are the selectors of the buttons that change only what is
     * shown, [ledTo] the pages a press opened with the words of what was pressed, [leftAlone] the buttons that lead to one
     * the instructions say to leave alone.
     */
    class Looked(
        val opened: List<Opened>,
        val onlyShow: Set<String>,
        val ledTo: Map<URI, String>,
        val leftAlone: Set<String>,
    )

    private val onlyShow = LinkedHashSet<String>()
    private val ledTo = LinkedHashMap<URI, String>()
    private val leftAlone = LinkedHashSet<String>()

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
        ledTo.clear()
        leftAlone.clear()
        val seen = known.mapNotNull { it.submitSelector }.toMutableSet()
        val named =
            page.snapshot.elements
                .filter { it.enabled && it.name.isNotBlank() && mayOpen(it.name) }
                // A text that only reacts to a click is pressed when it says what it opens.
                .filter { it.role == "button" || (it.role in PageSnapshot.OWN_ROLES && Keywords.containsStem(it.name, OPENING)) }
                .distinctBy { it.name.trim().lowercase() }
                .mapNotNull { button -> selectorOf(button, page)?.let { button.name to it } }
        // One of a name that stands on every page is not pressed on each; where it leads is known.
        leftAlone += named.map { it.second }.filter { it in context.leadAway }
        val buttons =
            named
                // A button called by a sign alone ("⇅") is pressed when it is known to change something.
                .filter { (name, selector) -> name.any(Char::isLetter) || (selector in changing && mayOpen(selector)) }
                .sortedBy { (name, selector) ->
                    when {
                        Keywords.containsStem(name, OPENING) -> 0
                        Keywords.containsStem(name, LEADING) -> 1
                        selector in changing -> 2
                        else -> 3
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
        steps(page, known, selectorOf).forEach { (button, form) ->
            if (context.lookedBehind.values.sum() >= context.settings.maxLooks || context.deadlinePassed()) return@forEach
            context.lookedBehind.merge(button, 1, Int::plus)
            nextStep(button, form, url)?.let { found += it }
        }
        cards(page).forEach { card ->
            if (context.lookedBehind.values.sum() >= context.settings.maxLooks || context.deadlinePassed()) return@forEach
            context.lookedBehind.merge("card of ${UrlPatterns.of(url)}", 1, Int::plus)
            val words = ownWords(card, page)
            behind(card.name, words ?: card.name, url, seen, page) { refOf(card) }?.takeIf { words != null }?.let { found += it }
        }
        return Looked(found, onlyShow.toSet(), ledTo.toMap(), leftAlone.toSet())
    }

    /** The forms of [page] that are one part of several: their buttons only lead on ([FormSteps]). */
    private fun steps(
        page: CapturedPage,
        known: List<FormModel>,
        selectorOf: (PageElement, CapturedPage) -> String?,
    ): List<Pair<String, FormModel>> =
        page.snapshot.elements
            .filter { it.role == "button" && FormSteps.leadsOn(it.name) }
            .mapNotNull { button ->
                val selector = selectorOf(button, page)
                known
                    .firstOrNull { it.submitSelector == selector && it.fields.isNotEmpty() }
                    // What the run would not send on ([FormParts.refusal]) hides a part no step could ever reach.
                    ?.takeIf { form ->
                        FormParts.refusal(
                            UrlPatterns.of(URI(page.snapshot.url)),
                            button.name,
                            form.fields.map { "${it.label} ${it.name}" },
                        ) ==
                            null
                    }?.let { checkNotNull(selector) to it }
            }.distinct()

    /**
     * The part behind [form], filled in and sent on with [button] while nothing is let out. A part with an address of its own
     * is a page like any other ([ledTo]), unless opened directly it does not show what it shows after the part before it.
     */
    private suspend fun nextStep(
        button: String,
        form: FormModel,
        url: URI,
    ): Opened? {
        try {
            val today =
                context
                    .now()
                    .wall
                    .atOffset(ZoneOffset.UTC)
                    .toLocalDate()
            val (shown, stopped) = pressed(url, FormSteps.values(form, today)) { button } ?: return null
            val at = runCatching { URI(shown.snapshot.url) }.getOrNull() ?: return null
            if (stopped.isNotEmpty() || !context.origin.contains(at)) return null
            if (UrlPatterns.of(at) != UrlPatterns.of(url) && context.policy.verdict(at) != LinkVerdict.Follow) {
                context.notes +=
                    "$role: the part after $button on ${UrlPatterns.of(url)} stands on ${UrlPatterns.of(at)}, which is left alone"
                return null
            }
            val before = form.fields.map { it.selector }.toSet()
            val forms = formsOf(shown, at).filter { next -> next.fields.any { it.selector !in before } }
            if (UrlPatterns.of(at) != UrlPatterns.of(url)) {
                val directly = if (context.capture.load(session, at).botCheck) null else context.capture.capture(session, role)
                val same = directly != null && directly.snapshot.url == shown.snapshot.url
                if (same && formsOf(directly, at).map { it.submitSelector }.containsAll(forms.map { it.submitSelector })) {
                    ledTo.putIfAbsent(at, wordsOf(button))
                    return null
                }
            }
            return Opened(
                shown,
                forms.map { it.copy(opener = button, behindForm = true, evidence = shown.evidence) },
            ).takeIf { forms.isNotEmpty() }
        } catch (e: BrowserContextLostException) {
            throw e
        } catch (e: BrowserActionException) {
            logger.debug { "The part after $button on ${UrlPatterns.display(url)} was not seen: ${e.message}" }
            return null
        }
    }

    private fun formsOf(
        page: CapturedPage,
        at: URI,
    ): List<FormModel> =
        PageHeuristics.inspect(page.snapshot, page.document, at).forms.filter { it.submitSelector != null && it.fields.isNotEmpty() }

    /** The page at [url] after a press while nothing that writes is let out, and what was held; null behind a bot check. */
    private suspend fun pressed(
        url: URI,
        typed: Map<String, String>,
        selector: suspend () -> String?,
    ): Pair<CapturedPage, List<String>>? {
        if (context.capture.load(session, url).botCheck) return null
        var stopped = emptyList<String>()
        val shown =
            try {
                session.lookBehind(selector() ?: return null, typed)
                // A dialog slides in, and may ask the site for what it shows.
                delay(OPENS_WITHIN)
                session.awaitDrawn(DRAWN_WITHIN)
                context.capture.capture(session, role)
            } finally {
                stopped = session.endLookBehind()
            }
        return shown to stopped
    }

    /**
     * The first and the last of the things on [page] that react to a click only by their look (a product, an account):
     * what opens behind one card of a list opens behind all of them, and what stands at the end is often of another kind.
     */
    private fun cards(page: CapturedPage): List<PageElement> =
        page.snapshot.elements
            .filter {
                it.role == PageSnapshot.CLICKABLE && it.enabled && !it.inDialog && mayOpen(it.name) &&
                    !Keywords.containsStem(it.name, OPENING)
            }.let { listOfNotNull(it.firstOrNull(), it.lastOrNull()) }
            .distinct()

    /** [card] on the page as it was loaded again; it has no words of its own to be found by. */
    private suspend fun refOf(card: PageElement): String? =
        session
            .snapshot()
            .elements
            .firstOrNull { it.role == card.role && it.name == card.name }
            ?.let { "[data-petek-ref=\"${it.ref}\"]" }

    /**
     * How [card] is pressed again later: by a line of its text that stands nowhere else on [page]. Null when it has none, and
     * then a form behind it cannot be opened again.
     */
    private fun ownWords(
        card: PageElement,
        page: CapturedPage,
    ): String? {
        val lines =
            page.snapshot.visibleText
                .lines()
                .map { it.trim() }
        return lines
            .filter { line -> line.any(Char::isLetter) && line.length <= MAX_LINE && line.none { it in NOT_IN_A_SELECTOR } }
            .firstOrNull { line -> line in card.name && lines.count { line in it } == 1 }
            ?.let { ":text-is(\"$it\")" }
    }

    private suspend fun behind(
        name: String,
        button: String,
        url: URI,
        seen: Set<String>,
        before: CapturedPage,
        selector: suspend () -> String? = { button },
    ): Opened? {
        try {
            val (shown, stopped) = pressed(url, emptyMap(), selector) ?: return null
            val at = runCatching { URI(shown.snapshot.url) }.getOrNull() ?: return null
            if (!context.origin.contains(at)) return null
            // Whatever that page sends while it opens, the button leads there.
            if (UrlPatterns.of(at) != UrlPatterns.of(url) && context.area.forbids(UrlPatterns.of(at))) {
                leftAlone += button
                context.leadAway += button
            }
            if (stopped.isNotEmpty()) return null
            if (UrlPatterns.of(at) != UrlPatterns.of(url)) {
                ledTo.putIfAbsent(at, wordsOf(button))
                return null
            }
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
        } catch (e: BrowserContextLostException) {
            throw e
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

    /** What [button] says, without the selector around it. */
    private fun wordsOf(button: String): String = QUOTED.find(button)?.groupValues?.get(1) ?: button

    /** "Español" or "EN": pressed, such a button leaves the rest of the site in another language. */
    private fun changesLanguage(name: String): Boolean = LooseForms.namesLanguage(name) || name.trim().uppercase() in LANGUAGE_CODES

    private fun mayOpen(name: String): Boolean =
        !changesLanguage(name) && !LinkPolicy.looksUnsafe(name) && !LinkPolicy.looksIrreversible(name) &&
            FormClassifier.buttonKind(name) !in DECIDING

    private companion object {
        /** A button of one name may stand on every page, or open another form on each. */
        const val SAME_BUTTON = 2

        /** The longest line of a card it is told by. */
        const val MAX_LINE = 60

        /** Quotes would end the selector, braces are placeholders of a campaign. */
        const val NOT_IN_A_SELECTOR = "\"\\{}"
        val QUOTED = Regex("\"([^\"]*)\"")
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

        /** Words of a button that leads on, where a link would do. */
        val LEADING =
            setOf("next", "continue", "cart", "basket", "checkout", "view", "detail", "history", "profile", "shop", "start", "begin") +
                setOf("növbəti", "davam", "səbət", "ətraflı", "bax", "tarixçə", "başla", "mağaza") +
                setOf("далее", "продолжить", "корзин", "оформить", "подробн", "истори", "начать") +
                setOf("devam", "ileri", "sepet", "detay", "geçmiş", "următor", "continu", "coș", "detalii")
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
