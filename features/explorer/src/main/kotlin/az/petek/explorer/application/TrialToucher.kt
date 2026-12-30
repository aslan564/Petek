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
import az.petek.browser.domain.awaitDrawn
import az.petek.core.time.HarnessClock
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.ActionModel
import az.petek.explorer.domain.FieldModel
import az.petek.explorer.domain.FormModel
import az.petek.explorer.domain.Keywords
import az.petek.explorer.domain.LinkPolicy
import az.petek.explorer.domain.NotOurs
import az.petek.explorer.domain.PageModel
import az.petek.explorer.domain.Provenance
import az.petek.explorer.domain.Resources
import az.petek.explorer.domain.SiteModelAccumulator
import az.petek.explorer.domain.TestApiProbe
import az.petek.explorer.domain.TrialOutcome
import az.petek.explorer.domain.TrialTouch
import az.petek.explorer.domain.UrlPatterns
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/**
 * Phase TRIAL_TOUCH: submits each observed CREATE form exactly once with harmless data made from its field types,
 * then stops. Only the explorer's use case starts it, and only with `allowWrites` on a target the [az.petek.explorer
 * .domain.TestTargetCheck] confirmed as test data. Rules that keep it harmless:
 *
 * - only forms that code classified CREATE (an LLM's reading of a button never makes a form writable), never login,
 *   sign-up, verification, approval or deletion forms, never a form sent to another site, never a form with a
 *   password or file field, never a form whose page, address or button looks destructive;
 * - one submission per form, from a logged-in role that was offered it (never as a visitor: the writers are the test
 *   company's accounts or, on a site without companies, the explorer's own account made in this exploration; what a
 *   visitor creates belongs to nobody Pətək made), on a page of the target's own origin; nothing is typed when the
 *   browser does not land on the page the form was seen on (a redirect to the sign-in page, another site), because the
 *   same selectors could then address another form;
 * - every text carries a unique marker (`Pətək sınaq …`) so the result can be recognised; at the end each object it
 *   created is deleted again through the site's own delete action on the object's page, and only when that page still
 *   shows the marker (Faza 17: in an admin account only Pətək-marked objects are made, and they are removed). An object
 *   without a delete action the explorer saw is left, and the notes say so with its marker.
 *
 * After submitting it looks at what happened: the marker on the submitter's page (accepted), an error-like message
 * (rejected), and whether the other viewpoints' open pages ([watchers], the visitor included) showed the marker live
 * within [ExplorerSettings.liveEffectTimeout]. The page an object opened on is then handed to [objectPages], so the
 * explorer learns what each role is offered on it.
 */
internal class TrialToucher(
    private val context: ExplorationContext,
    private val writers: Map<String, BrowserSession>,
    private val watchers: Map<String, BrowserSession>,
    private val clock: HarnessClock,
    private val testApi: TestApiProbe = TestApiProbe.NONE,
    /** The e-mail each writer is signed in with, to ask the test API for what it created. */
    private val accounts: Map<String, String> = emptyMap(),
    /**
     * Called once with the pages of the objects the touches created, one per kind of page, while the objects are still
     * there (before they are deleted again): the explorer looks at them as every role.
     */
    private val objectPages: suspend (List<URI>) -> Unit = {},
) {
    private var touched = 0

    /** An object a trial touch created: its page, the marker it carries and who created it. */
    private data class Created(
        val role: String,
        val url: URI,
        val marker: String,
        val name: String,
    )

    private val created = mutableListOf<Created>()

    suspend fun run() {
        val accumulator = context.accumulator
        for (action in accumulator.actions().filter { it.kind == ActionKind.CREATE }) {
            currentCoroutineContext().ensureActive()
            if (context.deadlinePassed()) return
            val page = accumulator.pages().firstOrNull { it.id == action.pageId } ?: continue
            val form = page.forms.firstOrNull { it.submitSelector == action.selector } ?: continue
            val refusal = refusal(action, page, form)
            if (refusal != null) {
                context.notes += "Trial touch skipped '${action.name}' on ${page.urlPattern}: $refusal"
                continue
            }
            val role = action.allowedRoles.firstOrNull { it in writers }
            if (role == null) {
                context.notes += "Trial touch skipped '${action.name}' on ${page.urlPattern}: no logged-in role given was offered it"
                continue
            }
            val url = accumulator.exampleUrl(page.urlPattern, role) ?: continue
            if (!context.origin.contains(url)) continue
            try {
                touch(action, page, form, role, url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BrowserActionException) {
                logger.warn { "Trial touch of ${action.id} failed: ${e.message}" }
                context.notes += "Trial touch of '${action.name}' on ${page.urlPattern} failed: ${e.message}"
            }
            context.modelUpdated()
        }
        val pages = created.map { it.url }.distinctBy(UrlPatterns::of)
        if (pages.isNotEmpty()) {
            objectPages(pages)
            context.modelUpdated()
        }
        cleanUp()
    }

    /** Deletes what the trial touches created, marker-checked, through the site's own delete action (see the class doc). */
    private suspend fun cleanUp() {
        for (item in created) {
            currentCoroutineContext().ensureActive()
            val pattern = UrlPatterns.of(item.url)
            val delete =
                context.accumulator.actions().firstOrNull { action ->
                    action.kind == ActionKind.DELETE &&
                        item.role in action.allowedRoles &&
                        context.accumulator
                            .pages()
                            .firstOrNull { it.id == action.pageId }
                            ?.urlPattern == pattern
                }
            val session = writers.getValue(item.role)
            try {
                session.navigate(item.url.toString())
                session.awaitDrawn()
                if (!session.isTextVisible(item.marker)) {
                    context.notes += "Trial touch did not delete $pattern: the page no longer shows '${item.marker}'"
                    continue
                }
                // The delete the explorer saw on this object page, else the page's one delete button (only on the
                // object's own page: a delete on a list could be another row's).
                val clicked =
                    if (delete != null) {
                        session.clickSelector(delete.selector)
                        true
                    } else {
                        val buttons = session.snapshot().elements.filter { it.enabled && DELETE_WORDS.matches(it.name.trim()) }
                        buttons.singleOrNull()?.let { session.click(it.ref) } != null
                    }
                if (!clicked) {
                    context.notes += "Trial touch left '${item.marker}' (${item.name}) on the site: no delete action was seen on $pattern"
                    continue
                }
                val gone =
                    withTimeoutOrNull(DELETE_TIMEOUT) {
                        while (session.isTextVisible(item.marker)) delay(POLL)
                        true
                    } ?: false
                context.notes +=
                    if (gone) {
                        "Trial touch deleted its object '${item.marker}' again ($pattern)"
                    } else {
                        "Trial touch could not delete '${item.marker}' ($pattern)"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BrowserActionException) {
                context.notes += "Trial touch could not delete '${item.marker}' ($pattern): ${e.message}"
            }
        }
    }

    private fun refusal(
        action: ActionModel,
        page: PageModel,
        form: FormModel,
    ): String? =
        when {
            form.kind != ActionKind.CREATE -> {
                "code classified the form as ${form.kind}, not CREATE"
            }

            form.method.uppercase() in NEVER_SENT -> {
                "the form is sent with ${form.method.uppercase()}"
            }

            NotOurs.reason(form, page.urlPattern) != null -> {
                NotOurs.reason(form, page.urlPattern)
            }

            form.fields.any { it.type in NEVER_FILLED } -> {
                "the form asks for a password or a file"
            }

            LinkPolicy.isAdminPage(page.urlPattern) && SiteModelAccumulator.ANONYMOUS in page.reachableBy -> {
                "it is an administration page open to everybody"
            }

            LinkPolicy.looksUnsafe(page.urlPattern, form.actionPath.orEmpty(), action.name, form.purpose) ||
                LinkPolicy.looksIrreversible(page.urlPattern, form.actionPath.orEmpty(), action.name, form.purpose) -> {
                "the form looks destructive"
            }

            form.fields.none { it.type !in SKIPPED_TYPES } -> {
                "the form has no field to fill"
            }

            else -> {
                null
            }
        }

    /**
     * Whether the site's test API answers with what [role] just created (Faza 25.2), asked before the object is cleaned
     * up; null when nobody can ask (no test API, no e-mail for the role) or it could not say.
     */
    private suspend fun servedByTestApi(
        action: ActionModel,
        page: PageModel,
        role: String,
        marker: String,
    ): Boolean? {
        val by = accounts[role] ?: return null
        val resource = Resources.created(action, page)
        return try {
            testApi.serves(resource, by, marker).also { served ->
                if (served == true) context.notes += "The test API serves $resource: it answered with the trial's object"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.debug { "The test API could not be asked about $resource (${e.message})" }
            null
        }
    }

    private suspend fun touch(
        action: ActionModel,
        page: PageModel,
        form: FormModel,
        role: String,
        url: URI,
    ) {
        val session = writers.getValue(role)
        val marker = "Pətək sınaq ${context.id.value.takeLast(MARKER_ID_CHARS)}-${++touched}"
        session.navigate(url.toString())
        session.awaitDrawn()
        val landed = addressOf(session)
        if (landed == null || !context.origin.contains(landed) || UrlPatterns.of(landed) != page.urlPattern) {
            val where = landed?.let { if (context.origin.contains(it)) UrlPatterns.of(it) else "another site" } ?: "an unknown address"
            context.notes += "Trial touch skipped '${action.name}' on ${page.urlPattern}: the browser landed on $where"
            return
        }
        val before =
            session
                .snapshot()
                .visibleText
                .lines()
                .toSet()
        form.fields.forEach { field -> fill(session, field, marker) }
        session.clickSelector(checkNotNull(form.submitSelector))
        val accepted = session.waitForText(marker, OWN_RESULT_TIMEOUT).found
        val after = session.snapshot()
        val messages =
            after.visibleText
                .lines()
                .map(String::trim)
                .filter { it.isNotEmpty() && it !in before && marker !in it }
                .take(MAX_MESSAGES)
        val outcome =
            when {
                accepted -> TrialOutcome.ACCEPTED
                messages.any { Keywords.containsStem(it, ERROR_WORDS) } -> TrialOutcome.REJECTED
                else -> TrialOutcome.UNCLEAR
            }
        val observers = watchers.filterKeys { it != role }
        val seenLiveBy = if (accepted) watch(observers, marker) else emptySet()
        val evidence = listOfNotNull(context.capture.screenshot(session, role))
        val landedAfter = addressOf(session)?.takeIf { context.origin.contains(it) }
        val urlAfter = landedAfter?.let { UrlPatterns.of(it) }
        if (accepted && landedAfter != null && urlAfter != null && UrlPatterns.ID in urlAfter) {
            created += Created(role, landedAfter, marker, action.name)
        } else if (accepted) {
            // No page of its own to delete it from: said, not forgotten. The test company's teardown removes it with
            // the company where the site has one.
            context.notes += "Trial touch left '$marker' (${action.name}) on the site: it opened no page of its own to delete it from"
        }
        val served = if (accepted) servedByTestApi(action, page, role, marker) else null
        context.accumulator.recordTrial(action.id, TrialTouch(role, outcome, marker, messages, urlAfter, seenLiveBy, evidence, served))
        if (accepted && observers.isNotEmpty() && seenLiveBy.isEmpty()) {
            context.raiseUnknown(
                "After '${action.name}' as $role, no other role (${observers.keys.sorted().joinToString()}) saw the new item " +
                    "live within ${context.settings.liveEffectTimeout.inWholeSeconds} s. Should they receive it live?",
                "Trial touch on ${page.urlPattern} with the text '$marker'.",
                page.id,
                Provenance.OBSERVED,
                evidence,
            )
        }
        logger.info { "Trial touch of ${action.id} as $role: $outcome, seen live by $seenLiveBy" }
    }

    /** Where [session] is now; null when that cannot be read. Cancellation is never swallowed. */
    private suspend fun addressOf(session: BrowserSession): URI? =
        try {
            URI(session.currentUrl())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.debug { "Reading the address of a trial touch failed: ${e.message}" }
            null
        }

    private suspend fun fill(
        session: BrowserSession,
        field: FieldModel,
        marker: String,
    ) {
        val value = valueFor(field, marker) ?: return
        if (field.type == "select") session.selectSelector(field.selector, value) else session.fillSelector(field.selector, value)
    }

    /** Harmless data for a field, or null to leave it as it is. */
    private fun valueFor(
        field: FieldModel,
        marker: String,
    ): String? {
        val today =
            clock
                .now()
                .wall
                .atOffset(ZoneOffset.UTC)
                .toLocalDate()
        return when (field.type) {
            "email" -> "explorer+$touched@example.com"
            "tel" -> "+994500000000"
            "number" -> "1"
            "url" -> "https://example.com"
            "date" -> today.toString()
            "datetime-local" -> "${today}T10:00"
            "time" -> "10:00"
            "month" -> today.toString().take(MONTH_CHARS)
            "color" -> "#336699"
            "select" -> field.options.firstOrNull()
            "textarea" -> "$marker: Pətək kəşfiyyatçısının sınaq qeydi"
            in SKIPPED_TYPES -> null
            else -> marker
        }
    }

    /** Roles whose open page shows [marker] within the live-effect timeout, watched in parallel. */
    private suspend fun watch(
        observers: Map<String, BrowserSession>,
        marker: String,
    ): Set<String> =
        coroutineScope {
            observers
                .map { (role, session) ->
                    async {
                        val seen =
                            try {
                                session.waitForText(marker, context.settings.liveEffectTimeout).found
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: BrowserActionException) {
                                logger.debug { "Watching $role for the trial marker failed: ${e.message}" }
                                false
                            }
                        role.takeIf { seen }
                    }
                }.awaitAll()
                .filterNotNull()
                .toSortedSet()
        }

    private companion object {
        val DELETE_TIMEOUT = 5.seconds
        val DELETE_WORDS = Regex("(?i)(sil|delete|remove|удалить)")
        val POLL = 200.milliseconds
        val NEVER_FILLED = setOf("password", "file")
        val NEVER_SENT = setOf("DELETE", "PUT", "PATCH")
        val SKIPPED_TYPES = setOf("checkbox", "radio", "hidden", "submit", "button", "reset", "image", "week", "range")
        val ERROR_WORDS =
            setOf(
                "error",
                "invalid",
                "required",
                "must",
                "cannot",
                "failed",
                "wrong",
                "not allowed",
                "xəta",
                "səhv",
                "tələb",
                "düzgün",
                "mütləq",
                "mümkün",
                "uğursuz",
                "boş",
                "icazə",
            )
        val OWN_RESULT_TIMEOUT = 5.seconds
        const val MAX_MESSAGES = 5
        const val MARKER_ID_CHARS = 6
        const val MONTH_CHARS = 7
    }
}
