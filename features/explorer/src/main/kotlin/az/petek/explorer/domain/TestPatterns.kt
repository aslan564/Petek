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

package az.petek.explorer.domain

import az.petek.evidence.domain.EvidenceTier

/**
 * Kinds of test the pattern library proposes (docs/PLAN.md Faza 6 "Test nümunələri kitabxanası", Faza 13 blind
 * patterns). [evidence] is the strongest tier a test of the kind can reach: an oracle check when the site has a test
 * API, else what the browser saw (UI and network), never the model's judgement. [siteWide] kinds need no action: they
 * are proposed even when the site model is empty.
 */
enum class TestPattern(
    val evidence: EvidenceTier,
    val siteWide: Boolean = false,
) {
    /** The normal use of the action works. */
    HAPPY_PATH(EvidenceTier.ORACLE_CONFIRMED),

    /** A role that must not use the action cannot see it and is refused by the server. */
    PERMISSION(EvidenceTier.UI_NETWORK),

    /** Two users do it at the same instant; exactly one succeeds. */
    RACE(EvidenceTier.UI_NETWORK),

    /** One user's action reaches the others live (1 -> N receivers). */
    REALTIME(EvidenceTier.UI_NETWORK),

    /** Empty and too-long input is refused. */
    BOUNDARY(EvidenceTier.UI_NETWORK),

    /** Doing it twice (double submit, second delete) does no harm. */
    IDEMPOTENCY(EvidenceTier.ORACLE_CONFIRMED),

    /** Someone else's object opened straight from the address bar is refused. */
    DIRECT_URL(EvidenceTier.UI_NETWORK),

    /** Links of the site's pages answer (no 4xx/5xx). */
    BROKEN_LINKS(EvidenceTier.UI_NETWORK, siteWide = true),

    /** Pages log no console error and none of their requests fail. */
    CONSOLE_ERRORS(EvidenceTier.UI_NETWORK, siteWide = true),

    /** No request of the site's pages is slow. */
    SLOW_ENDPOINTS(EvidenceTier.UI_NETWORK, siteWide = true),

    /** The back button returns to the page a user came from. */
    BACK_BUTTON(EvidenceTier.UI_NETWORK, siteWide = true),

    /** Pages fit a phone's screen. */
    MOBILE_VIEWPORT(EvidenceTier.UI_NETWORK, siteWide = true),

    /** A session whose cookies are gone no longer shows the signed-in user. */
    SESSION_EXPIRY(EvidenceTier.UI_NETWORK, siteWide = true),

    /** In-page links (`#section`) name an element that exists. */
    PAGE_ANCHORS(EvidenceTier.UI_NETWORK, siteWide = true),

    /** Every image of the pages loads. */
    BROKEN_IMAGES(EvidenceTier.UI_NETWORK, siteWide = true),

    /** Every image has an alt text (an empty one marks a decorative image). */
    IMAGE_ALT(EvidenceTier.UI_NETWORK, siteWide = true),

    /** Every page has a title, one main heading, a description and a language, and no two pages share a title. */
    PAGE_META(EvidenceTier.UI_NETWORK, siteWide = true),

    /** The links to other sites answer. */
    OUTBOUND_LINKS(EvidenceTier.UI_NETWORK, siteWide = true),

    /** Every language version of a page (`hreflang`) answers, says its language and names the page back. */
    LANGUAGE_MIRRORS(EvidenceTier.UI_NETWORK, siteWide = true),

    /** A list everyone sees (the visitor saw it list objects) is not empty for the testers. */
    EMPTY_LISTS(EvidenceTier.UI_NETWORK, siteWide = true),
}

/**
 * A test worth writing for action [actionId]. [priority] is 0..100 (higher first); [roles] are the roles the idea is
 * about: for PERMISSION the roles that must be refused, otherwise the roles seen using the action. [asked] says
 * how surely the owner's instructions mean the action or its page.
 */
data class TestIdea(
    val pattern: TestPattern,
    val actionId: String,
    val rationale: String,
    val priority: Int,
    val roles: List<String>,
    val asked: Asked = Asked.NO,
)

/**
 * Pure rules that turn a site model into test ideas. Per action kind:
 *
 * | kind | ideas |
 * |---|---|
 * | CREATE | HAPPY_PATH, BOUNDARY, IDEMPOTENCY, DIRECT_URL; REALTIME when the trial touch saw the result arrive live |
 * | APPROVE, REJECT | RACE, PERMISSION |
 * | DELETE | PERMISSION, IDEMPOTENCY |
 * | UPDATE, ASSIGN | HAPPY_PATH, PERMISSION; BOUNDARY for an UPDATE form of numbers alone |
 * | REGISTER, LOGIN, SUBMIT | HAPPY_PATH, BOUNDARY; IDEMPOTENCY for a SUBMIT form with a text field that is no search |
 * | NAVIGATE, OTHER | none |
 *
 * Every site also gets the site-wide blind checks ([TestPattern.siteWide], action id [SITE]), even with an empty model.
 * Any action some logged-in role was not offered also gets PERMISSION (with a higher priority, because the model saw
 * the difference). Owner instructions raise the priority of actions on a page whose address they give (+30), whose name
 * matches them (+25) or whose page matches them (+15), as [AskedArea] reads them. Ideas are ordered by priority, then
 * action id, then pattern; of several buttons of a page that say the same, all but the first come after the others.
 *
 * A button that only puts something out of the way ("Close this message", [Dismissals]) gets no idea whatever its kind,
 * and a form that is on many pages (a newsletter in the footer) gets its ideas once: on the page the owner asked about,
 * else on the first.
 */
class TestPatternLibrary {
    fun ideas(
        model: SiteModel,
        instructions: String? = null,
    ): List<TestIdea> {
        val area = AskedArea.of(instructions, model.target).within(model)
        val actions =
            model.actions
                .filterNot { Dismissals.isOne(it.name) }
                .map { action -> action to model.page(action.pageId) }
                .groupBy { (action, page) -> sameForm(action, page) ?: action.id }
                .values
                .map { same ->
                    val (action, page) = same.maxBy { (action, page) -> area.of(action, page) }
                    // A button of the site's frame stands on the asked page as on every other: it is no part of what was asked.
                    val framed = same.distinctBy { it.second?.id }.size >= FRAME_PAGES
                    Triple(action, page, if (framed) area.of(action, null) else area.of(action, page))
                }
        // "Add" beside every dish is one thing to try before the order itself; the others of its name come last.
        val repeated =
            actions
                .groupBy { (action) -> action.pageId to action.name }
                .values
                .flatMap { same -> same.map { it.first.id }.sorted().drop(1) }
                .toSet()
        return (actions.flatMap { (action, page, asked) -> ideasFor(action, page, asked) } + siteWide(model))
            .sortedWith(
                compareByDescending<TestIdea> { it.priority }
                    .thenBy { it.actionId in repeated }
                    .thenBy { it.actionId }
                    .thenBy { it.pattern.ordinal },
            )
    }

    /**
     * The blind checks every site gets, even one the explorer could not see into ([TestPattern.siteWide]); the expired
     * session check only where people sign in, since a site without accounts has no session to expire, and the empty
     * list check only where the visitor saw a list.
     */
    private fun siteWide(model: SiteModel): List<TestIdea> {
        val pages = model.pages.count { UrlPatterns.ID !in it.urlPattern }.coerceAtLeast(1)
        val patterns =
            TestPattern.entries.filter {
                it.siteWide &&
                    (it != TestPattern.SESSION_EXPIRY || hasSignIn(model)) &&
                    (it != TestPattern.EMPTY_LISTS || model.pages.any { page -> page.lists.isNotEmpty() })
            }
        return patterns.map { pattern ->
            TestIdea(
                pattern = pattern,
                actionId = SITE,
                rationale = "the site's pages ($pages seen): ${SITE_RATIONALE.getValue(pattern)} (${pattern.evidence.name.lowercase()})",
                priority = BASE_PRIORITY.getValue(pattern),
                roles = emptyList(),
            )
        }
    }

    /** Signs that people sign in: a logged-in role, pages refused to a visitor, or a sign-in or sign-up form. */
    private fun hasSignIn(model: SiteModel): Boolean =
        model.roles.any { !it.anonymous || it.deniedPatterns.isNotEmpty() } ||
            model.actions.any { it.kind in SIGN_IN_KINDS } ||
            model.pages.any { page -> page.forms.any { it.kind in SIGN_IN_KINDS } }

    /** What makes [action]'s form the same one wherever it stands: its button, its fields and the address it goes to; null when unknown. */
    private fun sameForm(
        action: ActionModel,
        page: PageModel?,
    ): Any? {
        val form = page?.forms?.firstOrNull { it.submitSelector == action.selector } ?: return null
        val address = action.httpPath ?: return null
        return listOf(action.kind, action.name, action.selector, address, form.fields.map { it.key })
    }

    private fun ideasFor(
        action: ActionModel,
        page: PageModel?,
        asked: Asked,
    ): List<TestIdea> {
        val patterns = LinkedHashSet(PATTERNS_BY_KIND[action.kind].orEmpty())
        if (action.kind == ActionKind.CREATE && action.triggersRealtime == true) patterns += TestPattern.REALTIME
        if (action.kind == ActionKind.CREATE) patterns += TestPattern.DIRECT_URL
        // A payment or a request is sent by a button that says neither "create" nor "add"; twice is wrong for it all the same.
        if (action.kind == ActionKind.SUBMIT && page?.let { sendsText(action, it) } == true) patterns += TestPattern.IDEMPOTENCY
        // A setting that is a number (a card's limit) has limits of its own; what may be left empty of a text setting nobody knows.
        if (action.kind == ActionKind.UPDATE && page?.let { asksNumbers(action, it) } == true) patterns += TestPattern.BOUNDARY
        val loggedInDifference = action.forbiddenRoles.isNotEmpty()
        if (loggedInDifference && action.kind !in NO_IDEAS) patterns += TestPattern.PERMISSION
        val boost = BOOST.getValue(asked)
        return patterns.map { pattern ->
            val observedBonus = if (pattern == TestPattern.PERMISSION && loggedInDifference) OBSERVED_DIFFERENCE_BONUS else 0
            TestIdea(
                pattern = pattern,
                actionId = action.id,
                rationale = rationale(pattern, action, page, boost),
                priority = (BASE_PRIORITY.getValue(pattern) + observedBonus + boost).coerceAtMost(MAX_PRIORITY),
                roles = if (pattern == TestPattern.PERMISSION) action.forbiddenRoles.sorted() else action.allowedRoles.sorted(),
                asked = asked,
            )
        }
    }

    /** Whether [action] sends a form of numbers alone. */
    private fun asksNumbers(
        action: ActionModel,
        page: PageModel,
    ): Boolean =
        page.forms.any { form ->
            form.submitSelector == action.selector && form.fields.isNotEmpty() && form.fields.all { it.type == "number" }
        }

    /** Whether [action] sends a form with a text of the user's own, not a search or a code from an e-mail. */
    private fun sendsText(
        action: ActionModel,
        page: PageModel,
    ): Boolean =
        page.forms.any { form ->
            form.submitSelector == action.selector && FormClassifier.READING_FORMS.none { form.purpose.startsWith(it) } &&
                form.fields.any { it.type == "text" || it.type == "textarea" }
        }

    private fun rationale(
        pattern: TestPattern,
        action: ActionModel,
        page: PageModel?,
        boost: Int,
    ): String {
        val subject = "${action.kind} '${action.name}'" + (page?.let { " on ${it.urlPattern}" } ?: "")
        val why =
            when (pattern) {
                TestPattern.HAPPY_PATH -> {
                    "the normal use must work"
                }

                TestPattern.PERMISSION -> {
                    if (action.forbiddenRoles.isEmpty()) {
                        "a role that must not use it has to be refused"
                    } else {
                        "${action.forbiddenRoles.sorted().joinToString()} were not offered it; the server must refuse them too"
                    }
                }

                TestPattern.RACE -> {
                    "two users deciding at the same instant must not both succeed"
                }

                TestPattern.REALTIME -> {
                    val receivers =
                        action.trial
                            ?.seenLiveBy
                            ?.sorted()
                            ?.joinToString()
                            .orEmpty()
                    "the trial touch saw $receivers receive it live; delivery to everyone must be measured"
                }

                TestPattern.BOUNDARY -> {
                    "a form with its text fields empty or a wrong e-mail must be refused, and a search must change its list"
                }

                TestPattern.IDEMPOTENCY -> {
                    val deletes = action.kind == ActionKind.DELETE
                    if (deletes) "deleting twice must do no harm" else "a double submit must not create two objects"
                }

                TestPattern.DIRECT_URL -> {
                    if (Drafts.saves(action)) {
                        "a draft must not open for anyone else who types its address, even where published ones are public"
                    } else {
                        "what it creates must not open for another tester who types its address"
                    }
                }

                else -> {
                    SITE_RATIONALE.getValue(pattern)
                }
            }
        return "$subject: $why" + if (boost > 0) " (matches the owner's instructions)" else ""
    }

    companion object {
        /** The action id of a site-wide idea: it is about the site's pages, not one action. */
        const val SITE = "site"
        const val MAX_PRIORITY = 100
        const val NAME_BOOST = 25
        const val PAGE_BOOST = 15
        const val ADDRESS_BOOST = 30
        private val BOOST =
            mapOf(Asked.NO to 0, Asked.BY_WORD to PAGE_BOOST, Asked.BY_NAME to NAME_BOOST, Asked.BY_ADDRESS to ADDRESS_BOOST)

        /** A form on this many pages belongs to the site's frame (its banner, its footer). */
        const val FRAME_PAGES = 3
        const val OBSERVED_DIFFERENCE_BONUS = 10

        val BASE_PRIORITY: Map<TestPattern, Int> =
            mapOf(
                TestPattern.HAPPY_PATH to 60,
                TestPattern.REALTIME to 55,
                TestPattern.PERMISSION to 50,
                TestPattern.RACE to 50,
                TestPattern.IDEMPOTENCY to 35,
                TestPattern.BOUNDARY to 30,
                TestPattern.DIRECT_URL to 45,
                TestPattern.CONSOLE_ERRORS to 40,
                TestPattern.BROKEN_LINKS to 35,
                TestPattern.SESSION_EXPIRY to 30,
                TestPattern.SLOW_ENDPOINTS to 25,
                TestPattern.BACK_BUTTON to 20,
                TestPattern.MOBILE_VIEWPORT to 20,
                TestPattern.BROKEN_IMAGES to 30,
                TestPattern.PAGE_ANCHORS to 25,
                TestPattern.OUTBOUND_LINKS to 25,
                TestPattern.PAGE_META to 20,
                TestPattern.IMAGE_ALT to 15,
                TestPattern.LANGUAGE_MIRRORS to 20,
                TestPattern.EMPTY_LISTS to 30,
            )

        private val SITE_RATIONALE: Map<TestPattern, String> =
            mapOf(
                TestPattern.BROKEN_LINKS to "every link must answer",
                TestPattern.CONSOLE_ERRORS to "no console error and no failed request",
                TestPattern.SLOW_ENDPOINTS to "no request may be slow",
                TestPattern.BACK_BUTTON to "the back button must return to the page",
                TestPattern.MOBILE_VIEWPORT to "the pages must fit a phone's screen",
                TestPattern.SESSION_EXPIRY to "an expired session must not show the signed-in user",
                TestPattern.PAGE_ANCHORS to "every in-page link must lead to a part of the page",
                TestPattern.BROKEN_IMAGES to "every image must load",
                TestPattern.IMAGE_ALT to "every image needs an alt text for screen readers",
                TestPattern.PAGE_META to "every page needs a title, one main heading, a description and a language",
                TestPattern.OUTBOUND_LINKS to "links to other sites must answer",
                TestPattern.LANGUAGE_MIRRORS to "every language version must answer, say its language and name the page back",
                TestPattern.EMPTY_LISTS to "a list the visitor saw must not be empty for the testers",
            )

        private val NO_IDEAS = setOf(ActionKind.NAVIGATE, ActionKind.OTHER)
        private val SIGN_IN_KINDS = setOf(ActionKind.LOGIN, ActionKind.REGISTER)

        val PATTERNS_BY_KIND: Map<ActionKind, List<TestPattern>> =
            mapOf(
                ActionKind.CREATE to listOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY, TestPattern.IDEMPOTENCY),
                ActionKind.APPROVE to listOf(TestPattern.RACE, TestPattern.PERMISSION),
                ActionKind.REJECT to listOf(TestPattern.RACE, TestPattern.PERMISSION),
                ActionKind.DELETE to listOf(TestPattern.PERMISSION, TestPattern.IDEMPOTENCY),
                ActionKind.UPDATE to listOf(TestPattern.HAPPY_PATH, TestPattern.PERMISSION),
                ActionKind.ASSIGN to listOf(TestPattern.HAPPY_PATH, TestPattern.PERMISSION),
                ActionKind.REGISTER to listOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY),
                ActionKind.LOGIN to listOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY),
                ActionKind.SUBMIT to listOf(TestPattern.HAPPY_PATH, TestPattern.BOUNDARY),
                ActionKind.NAVIGATE to emptyList(),
                ActionKind.OTHER to emptyList(),
            )
    }
}
