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

import az.petek.browser.domain.PageSnapshot
import az.petek.explorer.domain.ExplorationId
import az.petek.explorer.domain.FormModel
import az.petek.explorer.domain.FormTrialsProtocol
import az.petek.explorer.domain.MaySend
import az.petek.explorer.domain.PageAnalysis
import az.petek.explorer.domain.PageAnalysisProtocol
import az.petek.explorer.domain.PromptRedaction
import az.petek.llm.domain.LlmClient
import az.petek.llm.domain.LlmMessage
import az.petek.llm.domain.LlmRequest
import az.petek.llm.domain.LlmRole
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

private val logger = KotlinLogging.logger {}

/**
 * Asks the LLM the one structured question per page ([PageAnalysisProtocol]) and validates the answer in code.
 * A page whose visible elements are exactly the same as one already analysed (same pattern, e.g. seen by another
 * role) reuses that answer instead of paying for a new call. After [ExplorerSettings.maxConsecutiveLlmFailures]
 * failed calls in a row the analyst gives up for the rest of the exploration and says why in [disabledReason]; the
 * explorer then continues with what code finds.
 */
internal class PageAnalyst(
    private val llm: LlmClient,
    private val settings: ExplorerSettings,
    private val explorationId: ExplorationId,
) {
    private val cache = HashMap<String, PageAnalysis>()
    private val askedForms = HashSet<String>()
    private var formQuestions = 0
    private var consecutiveFailures = 0

    var calls = 0
        private set

    var answersRejected = 0
        private set

    var disabledReason: String? = null
        private set

    /** The validated analysis, or null when the LLM is disabled or this call failed. */
    suspend fun analyse(
        snapshot: PageSnapshot,
        urlPattern: String,
        viewer: String,
        instructions: String?,
        forms: List<FormModel>,
    ): PageAnalysis? {
        if (disabledReason != null) return null
        val key = cacheKey(snapshot, urlPattern)
        cache[key]?.let { return it }
        val shown = PromptRedaction.snapshot(snapshot, urlPattern)
        val request =
            LlmRequest(
                system = PageAnalysisProtocol.system(settings.language),
                messages =
                    listOf(
                        LlmMessage(
                            LlmRole.USER,
                            PageAnalysisProtocol.userMessage(
                                snapshot = shown,
                                viewer = viewer,
                                instructions = instructions,
                                forms = forms,
                                maxElements = settings.promptMaxElements,
                                maxTextChars = settings.promptMaxTextChars,
                            ),
                        ),
                    ),
                responseSchema = PageAnalysisProtocol.schema,
                maxOutputTokens = settings.llmMaxOutputTokens,
                label = "explorer/$explorationId$urlPattern",
            )
        calls++
        val response =
            try {
                llm.complete(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(urlPattern, e)
                return null
            }
        consecutiveFailures = 0
        val visibleToModel = shown.copy(elements = shown.elements.take(settings.promptMaxElements))
        val analysis =
            PageAnalysisProtocol.parse(
                output = response.output,
                snapshot = visibleToModel,
                maxActions = settings.maxActionsPerPage,
                maxUnknowns = settings.maxUnknownsPerPage,
            )
        if (analysis.rejected.isNotEmpty()) {
            answersRejected++
            logger.info { "LLM answer for $urlPattern partly rejected: ${analysis.rejected.joinToString("; ")}" }
        }
        cache[key] = analysis
        return analysis
    }

    /**
     * [forms] with the trials the LLM wrote for them ([FormTrialsProtocol]). Asked once per form, on at most
     * [ExplorerSettings.maxFormQuestions] pages; a form it says nothing about comes back as it was.
     */
    suspend fun withTrials(
        snapshot: PageSnapshot,
        urlPattern: String,
        reachableBy: Set<String>,
        instructions: String?,
        forms: List<FormModel>,
    ): List<FormModel> {
        val sent = forms.filter { MaySend.isAddressable(it) && MaySend.refusal(it, urlPattern, reachableBy) == null }
        // A form that stands on every page (a newsletter in the footer) is asked about once.
        val asked =
            FormTrialsProtocol.asked(sent).filterNot { formOf(it) in askedForms }
        if (disabledReason != null || asked.isEmpty() || formQuestions >= settings.maxFormQuestions) return forms
        askedForms += asked.map(::formOf)
        formQuestions++
        val shown = PromptRedaction.snapshot(snapshot, urlPattern)
        val message =
            FormTrialsProtocol.userMessage(shown, instructions, asked, settings.promptMaxElements, settings.formQuestionMaxTextChars)
        val request =
            LlmRequest(
                system = FormTrialsProtocol.system(settings.language),
                messages = listOf(LlmMessage(LlmRole.USER, message)),
                responseSchema = FormTrialsProtocol.schema,
                maxOutputTokens = settings.formQuestionMaxOutputTokens,
                label = "explorer/$explorationId$urlPattern#forms",
            )
        calls++
        val response =
            try {
                llm.complete(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed("the forms of $urlPattern", e)
                return forms
            }
        consecutiveFailures = 0
        val rejected = mutableListOf<String>()
        val trials = FormTrialsProtocol.parse(response.output, shown, asked, rejected)
        if (rejected.isNotEmpty()) {
            answersRejected++
            logger.info { "LLM answer for the forms of $urlPattern partly rejected: ${rejected.joinToString("; ")}" }
        }
        return forms.map { form -> trials[form]?.let { form.copy(trials = it) } ?: form }
    }

    private fun formOf(form: FormModel): String = form.submitSelector + form.fields.joinToString { it.selector }

    private fun failed(
        urlPattern: String,
        e: Exception,
    ) {
        consecutiveFailures++
        val reason = e.message ?: e::class.simpleName.orEmpty()
        logger.warn { "LLM call for $urlPattern failed ($consecutiveFailures in a row): $reason" }
        if (consecutiveFailures >= settings.maxConsecutiveLlmFailures) {
            disabledReason = "The LLM failed $consecutiveFailures times in a row (last: $reason); the rest was explored by code only."
        }
    }

    private fun cacheKey(
        snapshot: PageSnapshot,
        urlPattern: String,
    ): String =
        urlPattern + "\n" +
            snapshot.elements.joinToString("\n") { "${it.ref}|${it.role}|${it.name}|${it.testId.orEmpty()}|${it.enabled}" }
}
