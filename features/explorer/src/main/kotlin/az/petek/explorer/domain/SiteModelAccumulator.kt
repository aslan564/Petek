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

import az.petek.browser.domain.RealtimeTransport
import az.petek.core.ids.ArtifactId
import java.net.URI
import java.time.Instant

/** One page load as the crawler saw it, from one viewpoint ([role] is `anonymous` or a role name). */
data class PageObservation(
    val role: String,
    val urlPattern: String,
    val url: URI,
    val title: String,
    val purpose: String?,
    val forms: List<FormModel>,
    val testIds: List<String>,
    val linkCount: Int,
    val loadMs: Long?,
    val evidence: List<ArtifactId>,
    /** Object pages the page lists, with how many objects: recorded for the anonymous viewpoint only ([PageModel.lists]). */
    val lists: Map<String, Int> = emptyMap(),
    val table: Boolean = false,
    val rows: Boolean = false,
    /** The address with its query it was opened by ([PageModel.example]). */
    val example: String? = null,
)

/**
 * Grows the [SiteModel] while the explorer crawls, merging what every viewpoint saw: a page is one entry per URL
 * pattern whatever role loaded it, an action is one entry per element (a `data-testid` identifies it site-wide, other
 * selectors per page). Observed facts win over inferred ones: a kind or name found by code is never replaced by the
 * LLM's reading, which only fills gaps. [build] infers each action's forbidden roles by comparing roles.
 * Not thread-safe: one exploration uses one accumulator from one coroutine.
 */
class SiteModelAccumulator(
    private val target: URI,
) {
    private val roles = LinkedHashMap<String, RoleBuilder>()
    private val pages = LinkedHashMap<String, PageBuilder>()
    private val actionIdsByIdentity = LinkedHashMap<String, String>()

    /** Actions that lead to a page to be left alone, by their identities: never recorded again. */
    private val leftAlone = HashSet<String>()
    private val actions = LinkedHashMap<String, ActionBuilder>()
    private val realtime = LinkedHashMap<RealtimeTransport, RealtimeBuilder>()
    private val unknowns = mutableListOf<Unknown>()
    private val examples = LinkedHashMap<Pair<String, String>, URI>()

    /** Patterns of the pages somebody was shown a link to without a query: they open without one. */
    private val opensPlainly = HashSet<String>()

    /** Patterns of the pages a seed brought ([seed]). */
    private val seededPatterns = HashSet<String>()

    /**
     * Starts from [model] (Faza 18: the explorer goes on while a run goes): its roles, pages, actions, live updates and
     * questions are known before anything is loaded, and what this exploration sees is merged into them.
     */
    fun seed(model: SiteModel) {
        require(pages.isEmpty() && actions.isEmpty() && roles.isEmpty()) { "A model is seeded before anything is recorded" }
        model.roles.forEach { role ->
            roles[role.name] =
                RoleBuilder(role.name, role.anonymous).apply {
                    pageIds += role.pageIds
                    deniedPatterns += role.deniedPatterns
                    evidence.addCapped(role.evidence)
                }
        }
        model.pages.forEach { page ->
            pages[page.urlPattern] = PageBuilder(page.id, page.urlPattern).apply { load(page) }
            seededPatterns += page.urlPattern
        }
        model.actions.forEach { action ->
            val candidate =
                ActionCandidate(action.name, action.kind, action.selector, action.httpMethod, action.httpPath, action.provenance)
            val identity = Selectors.testIdOf(action.selector)?.let { "testid:$it" } ?: "${action.pageId}|${action.selector}"
            actionIdsByIdentity[identity] = action.id
            actions[action.id] =
                ActionBuilder(action.id, action.pageId, candidate, action.allowedRoles.firstOrNull() ?: ANONYMOUS, action.evidence).apply {
                    allowedRoles.clear()
                    allowedRoles += action.allowedRoles
                    triggersRealtime = action.triggersRealtime
                    trial = action.trial
                }
        }
        model.realtime.forEach { observation ->
            realtime[observation.transport] =
                RealtimeBuilder(observation.transport).apply {
                    details += observation.detail.split("; ").filter { it.isNotBlank() }
                    pages += observation.pages
                    roles += observation.roles
                    evidence.addCapped(observation.evidence)
                }
        }
        unknowns += model.unknowns
    }

    /** Whether the page with [urlPattern] came with the seed ([seed]): known, not to be learned again. */
    fun seeded(urlPattern: String): Boolean = urlPattern in seededPatterns

    fun role(
        name: String,
        anonymous: Boolean,
    ) {
        roles.getOrPut(name) { RoleBuilder(name, anonymous) }
    }

    /** The page id a pattern has (or will get) in this model. */
    fun pageIdOf(urlPattern: String): String = pages[urlPattern]?.id ?: uniquePageId(urlPattern)

    fun page(urlPattern: String): PageModel? = pages[urlPattern]?.let(::built)

    /** Pages as they stand, in discovery order. */
    fun pages(): List<PageModel> = pages.values.map(::built)

    /** A concrete address at which [role] loaded the page with [urlPattern], to go back to it later. */
    fun exampleUrl(
        urlPattern: String,
        role: String,
    ): URI? = examples[urlPattern to role]

    /** Adds [forms] a known page showed to [role] only after a button of it was pressed. */
    fun recordForms(
        role: String,
        pageId: String,
        forms: List<FormModel>,
    ) {
        pages.values.firstOrNull { it.id == pageId }?.add(role, forms)
    }

    /** A page of the site links to [url]. */
    fun recordLink(url: URI) {
        if (url.rawQuery == null && '?' !in url.rawFragment.orEmpty()) opensPlainly += UrlPatterns.of(url)
    }

    /** Merges one page load; returns the page as it stands now. */
    fun recordPage(observation: PageObservation): PageModel {
        val page = pages.getOrPut(observation.urlPattern) { PageBuilder(uniquePageId(observation.urlPattern), observation.urlPattern) }
        page.merge(observation)
        examples.putIfAbsent(observation.urlPattern to observation.role, observation.url)
        roleOf(observation.role).apply {
            pageIds += page.id
            evidence.addCapped(observation.evidence)
        }
        return built(page)
    }

    private fun built(page: PageBuilder): PageModel = page.build().let { if (page.pattern in opensPlainly) it.copy(example = null) else it }

    /** [role] asked for a page with [urlPattern] and was refused (401/403 or sent elsewhere). */
    fun recordDenied(
        role: String,
        urlPattern: String,
    ) {
        roleOf(role).deniedPatterns += urlPattern
    }

    /** Merges an action [role] was offered on page [pageId]; returns it when it is new to the model, else null. */
    fun recordAction(
        role: String,
        pageId: String,
        candidate: ActionCandidate,
        evidence: List<ArtifactId>,
    ): ActionModel? {
        val identity = identityOf(pageId, candidate.selector)
        if (identity in leftAlone) return null
        val existingId = actionIdsByIdentity[identity]
        if (existingId != null) {
            actions.getValue(existingId).merge(role, candidate, evidence)
            return null
        }
        val id = uniqueActionId(pageId, candidate)
        actionIdsByIdentity[identity] = id
        val builder = ActionBuilder(id, pageId, candidate, role, evidence)
        actions[id] = builder
        return builder.build(emptySet())
    }

    /** The button [selector] of page [pageId] was pressed for a look and changed only what the page shows ([ActionModel.onlyShows]). */
    fun recordOnlyShows(
        pageId: String,
        selector: String,
    ) {
        actionIdsByIdentity[identityOf(pageId, selector)]?.let(actions::get)?.onlyShows = true
    }

    /** The button [selector] of page [pageId] leads to a page to be left alone, so no step may press it. */
    fun leaveAlone(
        pageId: String,
        selector: String,
    ) {
        val identity = identityOf(pageId, selector)
        leftAlone += identity
        actionIdsByIdentity.remove(identity)?.let(actions::remove)
    }

    private fun identityOf(
        pageId: String,
        selector: String,
    ): String = Selectors.testIdOf(selector)?.let { "testid:$it" } ?: "$pageId|$selector"

    /** The actions of page [pageId] of [kind], by their selectors. */
    fun selectorsOf(
        pageId: String,
        kind: ActionKind,
    ): Set<String> = actions.values.filter { it.pageId == pageId && it.isA(kind) }.mapTo(LinkedHashSet()) { it.selector }

    fun recordTrial(
        actionId: String,
        trial: TrialTouch,
    ) {
        val action = actions[actionId] ?: return
        action.trial = trial
        if (trial.seenLiveBy.isNotEmpty()) action.triggersRealtime = true
    }

    /** Records a live-update transport seen on page [pageId]; returns true when the transport is new to the model. */
    fun recordRealtime(
        transport: RealtimeTransport,
        details: List<String>,
        pageId: String,
        role: String,
        evidence: List<ArtifactId>,
    ): Boolean {
        val isNew = transport !in realtime
        realtime.getOrPut(transport) { RealtimeBuilder(transport) }.apply {
            this.details.addAll(details.take(MAX_DETAILS))
            pages += pageId
            roles += role
            this.evidence.addCapped(evidence)
        }
        return isNew
    }

    /** Adds a question for the owner unless the same question was asked before; returns it when added. */
    fun recordUnknown(
        question: String,
        context: String,
        pageId: String?,
        provenance: Provenance,
        evidence: List<ArtifactId>,
    ): Unknown? {
        val normalized = normalize(question)
        if (normalized.isEmpty() || unknowns.any { normalize(it.question) == normalized }) return null
        val unknown = Unknown("u${unknowns.size + 1}", question.trim(), context.trim(), pageId, provenance, evidence.take(MAX_EVIDENCE))
        unknowns += unknown
        return unknown
    }

    /** Actions as they stand, with forbidden roles inferred so far. */
    fun actions(): List<ActionModel> = actions.values.map { it.build(forbidden(it)) }

    fun counts(findings: Int): ModelCounts =
        ModelCounts(
            pages = pages.size,
            forms = pages.values.sumOf { it.formCount },
            actions = actions.size,
            realtime = realtime.size,
            unknowns = unknowns.size,
            findings = findings,
        )

    fun build(
        version: Int,
        explorationId: ExplorationId,
        createdAt: Instant,
        partial: Boolean = false,
    ): SiteModel =
        SiteModel(
            version = version,
            explorationId = explorationId,
            target = target,
            createdAt = createdAt,
            pages = pages.values.map(::built),
            actions = actions(),
            roles = roles.values.map { it.build() },
            realtime = realtime.values.map { it.build() },
            unknowns = unknowns.toList(),
            partial = partial,
        )

    /**
     * Logged-in roles that loaded the action's page (or were refused it) without being offered the action.
     * Anonymous visitors are never listed: nearly everything is closed to them, which says nothing about permissions.
     */
    private fun forbidden(action: ActionBuilder): Set<String> {
        val page = pages.values.firstOrNull { it.id == action.pageId } ?: return emptySet()
        return roles.values
            .filter { !it.anonymous && it.name !in action.allowedRoles }
            .filter { it.name in page.reachableBy || page.pattern in it.deniedPatterns }
            .mapTo(LinkedHashSet()) { it.name }
    }

    private fun roleOf(name: String): RoleBuilder = roles.getOrPut(name) { RoleBuilder(name, name == ANONYMOUS) }

    private fun uniquePageId(pattern: String): String {
        val base = UrlPatterns.pageId(pattern)
        val taken = pages.values.map { it.id }.toSet()
        return Slugs.firstFree(base) { it !in taken }
    }

    private fun uniqueActionId(
        pageId: String,
        candidate: ActionCandidate,
    ): String {
        val base =
            Selectors.testIdOf(candidate.selector)?.let(Slugs::of)?.takeIf { it.isNotEmpty() }
                ?: "$pageId.${Slugs.of(candidate.name).ifEmpty { candidate.kind.name.lowercase() }}"
        return Slugs.firstFree(base) { it !in actions }
    }

    private class RoleBuilder(
        val name: String,
        val anonymous: Boolean,
    ) {
        val pageIds = LinkedHashSet<String>()
        val deniedPatterns = LinkedHashSet<String>()
        val evidence = LinkedHashSet<ArtifactId>()

        fun build() = RoleModel(name, anonymous, pageIds.toSet(), deniedPatterns.toSet(), Provenance.OBSERVED, evidence.toList())
    }

    private class PageBuilder(
        val id: String,
        val pattern: String,
    ) {
        private var title = ""
        private var purpose = ""
        val reachableBy = LinkedHashSet<String>()
        private val forms = LinkedHashMap<String, FormModel>()
        private val testIds = LinkedHashSet<String>()
        private var linkCount = 0
        private var loadMs: Long? = null
        private val evidence = LinkedHashSet<ArtifactId>()
        private val lists = LinkedHashMap<String, Int>()
        private var table = false
        private var rows = false
        private var example: String? = null

        val formCount: Int get() = forms.size

        /** Takes [page] as the model it comes from knows it (a seed). */
        fun load(page: PageModel) {
            title = page.title
            purpose = page.purpose
            reachableBy += page.reachableBy
            page.forms.forEach { forms[it.key] = it }
            testIds += page.testIds
            linkCount = page.linkCount
            loadMs = page.loadMs
            evidence.addCapped(page.evidence)
            lists.putAll(page.lists)
            table = page.table
            rows = page.rows
            example = page.example
        }

        fun merge(observation: PageObservation) {
            if (title.isBlank()) title = observation.title
            if (purpose.isBlank()) purpose = observation.purpose.orEmpty()
            reachableBy += observation.role
            add(observation.role, observation.forms)
            testIds.addAll(observation.testIds.take(MAX_TEST_IDS - testIds.size.coerceAtMost(MAX_TEST_IDS)))
            linkCount = maxOf(linkCount, observation.linkCount)
            if (loadMs == null) loadMs = observation.loadMs
            evidence.addCapped(observation.evidence)
            table = table || observation.table
            rows = rows || observation.rows
            example = example ?: observation.example
            observation.lists.forEach { (pattern, count) -> lists.merge(pattern, count, ::maxOf) }
        }

        fun add(
            role: String,
            found: List<FormModel>,
        ) {
            found.map { it.copy(seenBy = it.seenBy + role) }.forEach { form ->
                forms.merge(form.key, form) { old, new ->
                    val known = old.fields.map { it.key }.toSet()
                    old.copy(
                        fields = old.fields + new.fields.filter { it.key !in known },
                        evidence = (old.evidence + new.evidence).distinct().take(MAX_EVIDENCE),
                        trials = old.trials ?: new.trials,
                        seenBy = old.seenBy + new.seenBy,
                    )
                }
            }
        }

        fun build() =
            PageModel(
                id = id,
                urlPattern = pattern,
                title = title,
                purpose = purpose,
                reachableBy = reachableBy.toSet(),
                forms = forms.values.toList(),
                testIds = testIds.toList(),
                linkCount = linkCount,
                loadMs = loadMs,
                provenance = Provenance.OBSERVED,
                evidence = evidence.toList(),
                lists = lists.toMap(),
                table = table,
                rows = rows,
                example = example,
            )
    }

    private class ActionBuilder(
        val id: String,
        val pageId: String,
        first: ActionCandidate,
        role: String,
        evidence: List<ArtifactId>,
    ) {
        private var candidate = first
        val allowedRoles = linkedSetOf(role)
        private val evidence = LinkedHashSet<ArtifactId>().apply { addCapped(evidence) }
        var triggersRealtime: Boolean? = null
        var trial: TrialTouch? = null
        var onlyShows = false

        val selector: String get() = candidate.selector

        fun isA(kind: ActionKind): Boolean = candidate.kind == kind

        fun merge(
            role: String,
            other: ActionCandidate,
            evidence: List<ArtifactId>,
        ) {
            allowedRoles += role
            this.evidence.addCapped(evidence)
            if (candidate.provenance == Provenance.INFERRED && other.provenance == Provenance.OBSERVED) candidate = other
        }

        fun build(forbiddenRoles: Set<String>) =
            ActionModel(
                id = id,
                name = candidate.name,
                kind = candidate.kind,
                pageId = pageId,
                selector = candidate.selector,
                allowedRoles = allowedRoles.toSet(),
                forbiddenRoles = forbiddenRoles,
                triggersRealtime = triggersRealtime,
                httpMethod = candidate.httpMethod,
                httpPath = candidate.httpPath,
                trial = trial,
                provenance = candidate.provenance,
                evidence = evidence.toList(),
                onlyShows = onlyShows,
            )
    }

    private class RealtimeBuilder(
        val transport: RealtimeTransport,
    ) {
        val details = LinkedHashSet<String>()
        val pages = LinkedHashSet<String>()
        val roles = LinkedHashSet<String>()
        val evidence = LinkedHashSet<ArtifactId>()

        fun build() =
            RealtimeObservation(
                transport = transport,
                detail = details.take(MAX_DETAILS).joinToString("; "),
                pages = pages.toSet(),
                roles = roles.toSet(),
                provenance = Provenance.OBSERVED,
                evidence = evidence.toList(),
            )
    }

    companion object {
        /** The viewpoint name of the crawl without a session. */
        const val ANONYMOUS = "anonymous"

        const val MAX_EVIDENCE = 20
        private const val MAX_TEST_IDS = 200
        private const val MAX_DETAILS = 5

        private fun normalize(question: String): String =
            question
                .lowercase()
                .replace(Regex("\\s+"), " ")
                .trim()
                .trimEnd('?', '.', '!')

        private fun LinkedHashSet<ArtifactId>.addCapped(ids: List<ArtifactId>) {
            ids.forEach { if (size < MAX_EVIDENCE) add(it) }
        }
    }
}
