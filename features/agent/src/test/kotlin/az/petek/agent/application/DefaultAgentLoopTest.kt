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

package az.petek.agent.application

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.AgentVariableKeys
import az.petek.agent.domain.EvidenceLevel
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.JsonDecisionProtocol
import az.petek.agent.domain.RepeatedStateLoopDetector
import az.petek.agent.domain.ScreenshotPolicy
import az.petek.agent.domain.UploadFiles
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.FakeVerification
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.DialogEvent
import az.petek.browser.domain.DialogType
import az.petek.browser.domain.FrameView
import az.petek.browser.domain.NetworkObservation
import az.petek.browser.domain.OpenedPage
import az.petek.browser.domain.PageAnswer
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.PageTiming
import az.petek.browser.testing.FakeBrowserSession
import az.petek.core.error.PetekException
import az.petek.core.testing.FakeHarnessClock
import az.petek.core.testing.SequentialIdGenerator
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.domain.StepKind
import az.petek.evidence.domain.StepStatus
import az.petek.evidence.testing.InMemoryArtifactStore
import az.petek.evidence.testing.InMemoryEvidence
import az.petek.llm.domain.LlmClient
import az.petek.llm.domain.LlmException
import az.petek.llm.domain.LlmRequest
import az.petek.llm.testing.ScriptedLlmClient
import az.petek.mail.application.AwaitVerificationUseCase
import az.petek.mail.domain.MailPurpose
import az.petek.mail.domain.MailboxException
import az.petek.mail.domain.VerificationCode
import az.petek.oracle.domain.OracleException
import az.petek.oracle.domain.TargetOracle
import az.petek.oracle.testing.FakeTargetOracle
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAgentLoopTest {
    private val clock = FakeHarnessClock()
    private val ids = SequentialIdGenerator()
    private val evidence = InMemoryEvidence()
    private val artifacts = InMemoryArtifactStore()
    private val verification = FakeVerification()
    private val oracle = FakeTargetOracle()
    private val protocol = JsonDecisionProtocol()
    private val identity = AgentTestData.itEmployee
    private val password = identity.password.reveal()
    private val browser = loginPage(FakeBrowserSession("a04", clock))
    private val runtime = AgentTestData.runtime(browser, identity)

    /** A login page whose password field echoes what was typed, like a careless site would. */
    private fun loginPage(session: FakeBrowserSession): FakeBrowserSession {
        session.url = "https://staging.portal.test/login"
        session.snapshotProvider = {
            val typed =
                session.actions
                    .lastOrNull { it.startsWith("fill 2=") }
                    ?.removePrefix("fill 2=")
                    ?.removeSuffix(" +submit")
            PageSnapshot(
                url = session.url,
                title = "Demo Portal",
                elements =
                    listOf(
                        PageElement(1, "textbox", "E-poçt", "input", "login-email", null, true),
                        PageElement(2, "textbox", "Şifrə", "input", "login-password", typed, true),
                        PageElement(3, "button", "Daxil ol", "button", "login-submit", null, true),
                        PageElement(4, "combobox", "Departament", "select", "ticket-department", null, true),
                        PageElement(5, "textbox", "Kod", "input", "verify-code", null, true),
                    ),
                visibleText = "Xoş gəlmisiniz",
            )
        }
        return session
    }

    private fun decision(
        tool: String,
        args: String = "",
    ) = """{"reason": "next step", "tool": "$tool"${if (args.isEmpty()) "" else ", $args"}}"""

    private fun scripted(
        vararg answers: String,
        before: suspend (LlmRequest) -> Unit = {},
    ): ScriptedLlmClient {
        val queue = ArrayDeque(answers.toList())
        return ScriptedLlmClient { request ->
            before(request)
            val next =
                synchronized(queue) { queue.removeFirstOrNull() } ?: throw AssertionError("The LLM was asked more often than scripted")
            Json.parseToJsonElement(next).jsonObject
        }
    }

    private fun loop(
        llm: LlmClient,
        mail: AwaitVerificationUseCase = verification,
        testApi: TargetOracle = oracle,
        timeSource: TimeSource = TimeSource.Monotonic,
        uploads: UploadFiles = UploadFiles.NONE,
        screenshots: ScreenshotPolicy = ScreenshotPolicy.EVERY_ACTION,
        level: EvidenceLevel = EvidenceLevel.STANDARD,
        nearlyFull: () -> Boolean = { false },
    ) = DefaultAgentLoop(
        llm = llm,
        protocol = protocol,
        loopDetectorFactory = { RepeatedStateLoopDetector() },
        recorder = evidence,
        artifacts = artifacts,
        verification = mail,
        oracle = testApi,
        prompts = PromptBuilder(protocol),
        resolver = PlaceholderResolver(),
        clock = clock,
        ids = ids,
        timeSource = timeSource,
        uploads = uploads,
        screenshots = screenshots,
        level = level,
        nearlyFull = nearlyFull,
    )

    private suspend fun execute(
        llm: LlmClient,
        maxSteps: Int = 20,
        timeout: Duration = 10.minutes,
        target: AgentRuntime = runtime,
        mail: AwaitVerificationUseCase = verification,
        testApi: TargetOracle = oracle,
    ): ActionOutcome =
        loop(llm, mail, testApi).execute(target, "Daxil ol və elan yarat", AgentTestData.step(maxSteps = maxSteps, timeout = timeout))

    /** The fake test API with counted phone-code lookups; the first [failures] of them throw [failure]. */
    private class CountingOracle(
        private val delegate: FakeTargetOracle,
        private val failure: OracleException? = null,
        private val failures: Int = Int.MAX_VALUE,
    ) : TargetOracle by delegate {
        val otpLookups = mutableListOf<String>()

        override suspend fun latestOtp(phone: String): String? {
            otpLookups += phone
            if (failure != null && otpLookups.size <= failures) throw failure
            return delegate.latestOtp(phone)
        }
    }

    private fun ScriptedLlmClient.userTurn(index: Int): String = requests[index].messages.single().content

    private fun artifactsOf(type: ArtifactType) = evidence.artifactList.filter { it.type == type }

    @Test
    fun `a task that reaches done succeeds with the reported object id`() =
        runTest {
            val llm =
                scripted(
                    decision("navigate", """"url": "/login""""),
                    decision("type", """"ref": 1, "text": "{self.email}""""),
                    decision("type", """"ref": 2, "text": "{self.password}", "submit": true"""),
                    decision("select", """"ref": 4, "option": "IT""""),
                    decision("done", """"summary": "Elan yaradıldı", "object_id": "a42""""),
                )

            val outcome = execute(llm)

            outcome shouldBe ActionOutcome(ActionStatus.SUCCEEDED, "Elan yaradıldı", objectId = "a42", stepsTaken = 5)
            browser.actions shouldContainExactly
                listOf("navigate /login", "fill 1=${identity.email}", "fill 2=$password +submit", "select 4=IT")
            runtime.variables[AgentVariableKeys.LAST_OBJECT_ID] shouldBe "a42"
        }

    @Test
    fun `a pause waits the seconds it names and passes, and pausing again on the same page is not a loop`() =
        runTest {
            val llm =
                scripted(
                    decision("pause", """"seconds": 5"""),
                    decision("pause", """"seconds": 5"""),
                    decision("pause", """"seconds": 5"""),
                    decision("done", """"summary": "ok""""),
                )

            val outcome = execute(llm)

            outcome.status shouldBe ActionStatus.SUCCEEDED
            currentTime shouldBe 15_000
            browser.actions.shouldBeEmpty()
            llm.userTurn(1) shouldContain "OK: waited 5 s."
            evidence.stepList.filter { it.action == "pause 5 s" }.map { it.status } shouldContainExactly List(3) { StepStatus.PASSED }
        }

    @Test
    fun `upload_file attaches a test file by its name, and a file outside the test files is never attached`() =
        runTest {
            val report = Path.of("/data/uploads/report.pdf")
            val uploads =
                object : UploadFiles {
                    override fun find(name: String) =
                        if (name == "report.pdf") {
                            UploadFiles.Lookup.Found(report)
                        } else {
                            UploadFiles.Lookup.Refused("there is no test file '$name' (test files: report.pdf)")
                        }
                }
            val llm =
                scripted(
                    decision("upload_file", """"ref": 1, "file": "/home/me/.ssh/id_rsa""""),
                    decision("upload_file", """"ref": 1, "file": "report.pdf""""),
                    decision("done", """"summary": "ok""""),
                )

            val outcome = loop(llm, uploads = uploads).execute(runtime, "Hesabatı yüklə", AgentTestData.step())

            outcome.status shouldBe ActionStatus.SUCCEEDED
            browser.actions shouldContainExactly listOf("upload [1] report.pdf")
            llm.userTurn(1) shouldContain "Cannot attach \"/home/me/.ssh/id_rsa\": there is no test file"
            llm.userTurn(2) shouldContain "OK: attached \"report.pdf\"."
        }

    @Test
    fun `with an action gap the tester's requests are that far apart however fast the AI answers, typing is not slowed`() =
        runTest {
            val sent = mutableListOf<Pair<String, Long>>()
            browser.onAction = { sent += it to testScheduler.currentTime }
            val llm =
                scripted(
                    decision("navigate", """"url": "/login""""),
                    decision("type", """"ref": 1, "text": "{self.email}""""),
                    decision("type", """"ref": 2, "text": "{self.password}", "submit": true"""),
                    decision("click", """"ref": 3"""),
                    decision("done", """"summary": "ok""""),
                )

            loop(llm, timeSource = testScheduler.timeSource)
                .execute(runtime, "Daxil ol", AgentTestData.step().copy(actionGap = 3.seconds))

            sent.map { it.second } shouldContainExactly listOf(0L, QUIET_MS, 3_000L, 6_000L)
        }

    /** Plays a site that answers the action [on] only after [after]: until then the request is pending and the page is the old one. */
    private fun TestScope.answersLate(
        on: String,
        after: Duration,
        open: Int = 0,
    ): () -> Int {
        var message = ""
        var reads = 0
        val page = browser.snapshotProvider
        browser.observation = NetworkObservation(emptySet(), emptyList(), pendingCalls = open)
        browser.snapshotProvider = {
            reads++
            page().let { it.copy(visibleText = it.visibleText + message) }
        }
        browser.onAction = { action ->
            if (action.startsWith(on)) {
                browser.observation = browser.observation.copy(pendingCalls = open + 1)
                backgroundScope.launch {
                    delay(after)
                    message = "\nBu ad artıq var"
                    browser.observation = browser.observation.copy(pendingCalls = open)
                }
            }
        }
        return { reads }
    }

    @Test
    fun `an answer that comes after the click is in the very next question, and the page is read once a decision`() =
        runTest {
            val reads = answersLate("click 3", 1_500.milliseconds)
            val llm = scripted(decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""))

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            llm.userTurn(1) shouldContain "OK: clicked. The address stayed the same. New text: Bu ad artıq var."
            reads() shouldBe 2
            currentTime shouldBe 1_500 + QUIET_MS
        }

    @Test
    fun `an uncaught error of the page's code after an action is told to the AI and kept in the step, once`() =
        runTest {
            val broken =
                PageHealth(
                    listOf("Failed to load resource", "uncaught: TypeError: x is undefined\n    at a.js:1"),
                    emptyList(),
                    emptyList(),
                )
            browser.onAction = { if (it.startsWith("click 3")) browser.pageHealth = broken }
            val llm =
                scripted(
                    decision("click", """"ref": 2"""),
                    decision("click", """"ref": 3"""),
                    decision("click", """"ref": 3"""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            val told = "The page's own code failed after this: TypeError: x is undefined."
            llm.userTurn(1) shouldNotContain "own code failed"
            llm.userTurn(2) shouldContain told
            llm.userTurn(3).split(told).size shouldBe 2
            evidence.stepList.map { it.detail.orEmpty().contains(told) } shouldBe listOf(false, true, false, false)
        }

    @Test
    fun `the answer to a form is in the very next question`() =
        runTest {
            answersLate("click 3", 700.milliseconds)
            val llm =
                scripted(fillForm("""{"ref": 1, "text": "{self.email}"}""", 3), decision("done", """"summary": "ok""""))

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            llm.userTurn(1) shouldContain "and clicked [3]. The address stayed the same. New text: Bu ad artıq var."
        }

    @Test
    fun `a call that was open before the click is not waited for`() =
        runTest {
            answersLate("nothing", Duration.ZERO, open = 1)
            val llm = scripted(decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""))

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            currentTime shouldBe QUIET_MS
        }

    @Test
    fun `an answer that does not come holds the tester for two seconds, then the AI reads the page as it is`() =
        runTest {
            answersLate("click 3", 1.minutes)
            val llm = scripted(decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""))

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            currentTime.milliseconds shouldBe DefaultAgentLoop.ANSWER_TIMEOUT
            llm.userTurn(1) shouldNotContain "Bu ad artıq var"
        }

    @Test
    fun `typing takes no extra time unless the field itself asks the site something`() =
        runTest {
            answersLate("fill 5", 300.milliseconds)
            val llm =
                scripted(
                    decision("type", """"ref": 1, "text": "a""""),
                    decision("type", """"ref": 5, "text": "b""""),
                    decision("done", """"summary": "ok""""),
                )
            val asked = mutableListOf<Long>()

            execute(
                ScriptedLlmClient {
                    asked += currentTime
                    llm.complete(it).output
                },
            ).status shouldBe ActionStatus.SUCCEEDED

            asked shouldContainExactly listOf(0L, 0L, 300 + QUIET_MS)
            llm.userTurn(2) shouldContain "New text: Bu ad artıq var."
        }

    @Test
    fun `when the site answers 429 the tester waits longer each time before going on, and the AI reads why`() =
        runTest {
            browser.onAction = { action ->
                browser.pageHealth =
                    if (action == "click 3") PageHealth(emptyList(), listOf("POST /api/login -> 429"), emptyList()) else PageHealth.NONE
            }
            val llm =
                scripted(
                    decision("click", """"ref": 3"""),
                    decision("click", """"ref": 3"""),
                    decision("type", """"ref": 1, "text": "x""""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm)

            // The first click got 429: the second waits 5 s first, got 429 again, so typing waits 10 s first.
            currentTime shouldBe 15_000 + 2 * QUIET_MS
            llm.userTurn(1) shouldNotContain "429"
            llm.userTurn(2) shouldContain "OK: clicked. The site answered 429 Too Many Requests; waited 5 s before this action."
            llm.userTurn(3) shouldContain "OK: typed. The site answered 429 Too Many Requests; waited 10 s before this action."
        }

    private fun fillForm(
        fields: String,
        submitRef: Int? = null,
    ) = decision("fill_form", """"fields": [$fields]""" + (submitRef?.let { """, "submit_ref": $it""" } ?: ""))

    @Test
    fun `fill_form fills a whole form in one decision, chooses in a select and clicks submit last`() =
        runTest {
            val llm =
                scripted(
                    fillForm("""{"ref": 1, "text": "{self.email}"}, {"ref": 2, "text": "{self.password}"}, {"ref": 4, "text": "IT"}""", 3),
                    decision("done", """"summary": "ok""""),
                )

            val outcome = execute(llm)

            outcome shouldBe ActionOutcome(ActionStatus.SUCCEEDED, "ok", stepsTaken = 2)
            llm.requests shouldHaveSize 2
            browser.actions shouldContainExactly listOf("fill 1=${identity.email}", "fill 2=$password", "select 4=IT", "click 3")
        }

    @Test
    fun `every field of fill_form is its own evidence, and the model reads one summary of the form`() =
        runTest {
            val llm =
                scripted(
                    fillForm("""{"ref": 1, "text": "{self.email}"}, {"ref": 2, "text": "{self.password}"}""", 3),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm)

            val steps = evidence.stepList
            steps.map { it.action } shouldContainExactly
                listOf(
                    "fill_form 1/3: type [1] (E-poçt) \"{self.email}\"",
                    "fill_form 2/3: type [2] (Şifrə) \"{self.password}\"",
                    "fill_form 3/3: click [3] \"Daxil ol\"",
                    "done success=true \"ok\"",
                )
            steps.forEach { it.llmReason shouldBe "next step" }
            steps.forEach { it.detail!! shouldNotContain password }
            artifactsOf(ArtifactType.SCREENSHOT).map { it.stepId } shouldContainExactly steps.map { it.stepId }
            val nextTurn = llm.userTurn(1)
            nextTurn shouldContain "fill_form [1] (E-poçt), [2] (Şifrə) +submit [3]"
            nextTurn shouldContain "OK: filled 2 fields and clicked [3]."
            nextTurn shouldNotContain password
        }

    @Test
    fun `fill_form is checked whole before anything is typed`() =
        runTest {
            val refusals =
                listOf(
                    fillForm("""{"ref": 1, "text": "{self.email}"}, {"ref": 99, "text": "x"}""") to
                        "Element [99] is not on the current page",
                    fillForm("""{"ref": 1, "text": "ceo@company.example"}, {"ref": 2, "text": "{self.password}"}""") to
                        "'ceo@company.example'",
                    fillForm("""{"ref": 1, "text": "{self.email}"}""", submitRef = 77) to "Element [77] is not on the current page",
                )

            refusals.forEach { (form, refusal) ->
                val llm = scripted(form, decision("done", """"summary": "ok""""))
                execute(llm)
                llm.userTurn(1) shouldContain refusal
            }
            browser.actions shouldBe emptyList()
        }

    @Test
    fun `a field that fails stops the form and tells the model what was done`() =
        runTest {
            browser.failOn = { it.startsWith("fill 2=") }
            val llm =
                scripted(
                    fillForm("""{"ref": 1, "text": "{self.email}"}, {"ref": 2, "text": "{self.password}"}, {"ref": 4, "text": "IT"}""", 3),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm)

            browser.actions shouldContainExactly listOf("fill 1=${identity.email}")
            evidence.stepList.map { it.status } shouldContainExactly listOf(StepStatus.PASSED, StepStatus.ERROR, StepStatus.PASSED)
            val nextTurn = llm.userTurn(1)
            nextTurn shouldContain "filled 1 of 3 fields, then field [2] failed"
            nextTurn shouldContain "the rest was not done"
            nextTurn shouldNotContain password
        }

    @Test
    fun `a page that changes in the middle of a form stops the rest`() =
        runTest {
            browser.onAction = { action -> if (action.startsWith("fill 1=")) browser.url = "https://staging.portal.test/welcome" }
            val llm =
                scripted(
                    fillForm("""{"ref": 1, "text": "{self.email}"}, {"ref": 2, "text": "{self.password}"}""", 3),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm)

            browser.actions shouldContainExactly listOf("fill 1=${identity.email}")
            llm.userTurn(1) shouldContain "The page changed to https://staging.portal.test/welcome after field [1]; the rest was not done."
        }

    @Test
    fun `a form counts as one decision and is finished even on the last decision of the budget`() =
        runTest {
            val outcome = execute(scripted(fillForm("""{"ref": 1, "text": "{self.email}"}, {"ref": 4, "text": "IT"}""", 3)), maxSteps = 1)

            browser.actions shouldContainExactly listOf("fill 1=${identity.email}", "select 4=IT", "click 3")
            outcome.failureReason shouldBe FailureReason.STEP_LIMIT
            outcome.stepsTaken shouldBe 1
        }

    @Test
    fun `the same form chosen again and again on an unchanged page is a loop`() =
        runTest {
            val same = fillForm("""{"ref": 1, "text": "{self.email}"}, {"ref": 4, "text": "IT"}""")

            val outcome = execute(scripted(same, same, same))

            outcome.failureReason shouldBe FailureReason.LOOP_DETECTED
            browser.actions shouldContainExactly
                listOf("fill 1=${identity.email}", "select 4=IT", "fill 1=${identity.email}", "select 4=IT")
        }

    @Test
    fun `every turn is recorded as a DO step with its artifacts`() =
        runTest {
            execute(
                scripted(
                    decision("navigate", """"url": "/login""""),
                    decision("type", """"ref": 2, "text": "{self.password}", "submit": true"""),
                    decision("click", """"ref": 3"""),
                    decision("done", """"summary": "ok""""),
                ),
            )

            val steps = evidence.stepList
            steps.map { it.action } shouldContainExactly
                listOf(
                    "navigate /login",
                    "type [2] (Şifrə) \"{self.password}\" +submit",
                    "click [3] \"Daxil ol\"",
                    "done success=true \"ok\"",
                )
            steps.forEach { step ->
                step.kind shouldBe StepKind.DO
                step.status shouldBe StepStatus.PASSED
                step.llmReason shouldBe "next step"
                step.runId shouldBe AgentTestData.RUN_ID
                step.agentId shouldBe identity.agentId
                step.scenarioStep shouldBe "announce"
                step.correlationId shouldBe AgentTestData.CORRELATION_ID
            }
            steps.last().detail!! shouldContain "outcome: SUCCEEDED: ok"
            artifactsOf(ArtifactType.SCREENSHOT).map { it.stepId } shouldContainExactly steps.map { it.stepId }
            artifactsOf(ArtifactType.A11Y).map { it.stepId } shouldContainExactly listOf(steps.first().stepId, steps.last().stepId)
        }

    @Test
    fun `a dialog opened by an action is shown to the model and recorded in the step detail`() =
        runTest {
            browser.onAction = { action -> if (action == "click 3") browser.openDialog(DialogType.CONFIRM, "Çıxmaq istəyirsiniz?") }
            val llm = scripted(decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""))

            execute(llm)

            val clicked = evidence.stepList.first()
            clicked.detail shouldBe "OK: clicked. Browser dialogs (accepted): confirm \"Çıxmaq istəyirsiniz?\"."
            llm.userTurn(1) shouldContain
                "1. click [3] \"Daxil ol\" -> OK: clicked. Browser dialogs (accepted): confirm \"Çıxmaq istəyirsiniz?\"."
            evidence.stepList.last().detail!! shouldNotContain "Browser dialogs"
        }

    @Test
    fun `a dialog echoing the password reaches neither the model nor the evidence`() =
        runTest {
            browser.onAction = { action -> if (action == "click 3") browser.openDialog(DialogType.ALERT, "Parolunuz: $password") }
            val llm = scripted(decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""))

            execute(llm)

            evidence.stepList.first().detail shouldBe "OK: clicked. Browser dialogs (accepted): alert \"Parolunuz: {self.password}\"."
            llm.requests.forEach { request -> request.messages.single().content shouldNotContain password }
        }

    @Test
    fun `dialogs that cannot be read never fail the turn`() =
        runTest {
            val broken =
                object : BrowserSession by browser {
                    override suspend fun drainDialogs(): List<DialogEvent> = throw BrowserActionException("page crashed")
                }
            val llm = scripted(decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""))

            val outcome = execute(llm, target = AgentTestData.runtime(broken, identity))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            evidence.stepList.first().detail shouldBe "OK: clicked."
        }

    @Test
    fun `step timings come from the harness clock`() =
        runTest {
            execute(
                scripted(decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""), before = {
                    clock.advance(1500.milliseconds)
                }),
            )

            evidence.stepList.map { it.durationMs } shouldContainExactly listOf(1500L, 1500L)
            val (first, second) = evidence.stepList
            first.endedAt shouldBe first.startedAt.plusMillis(1500)
            second.startedAt shouldBe first.endedAt
        }

    @Test
    fun `the password never reaches the model or the evidence even when the page echoes it`() =
        runTest {
            val llm =
                scripted(
                    decision("type", """"ref": 2, "text": "{self.password}""""),
                    decision("read_text", """"selector": "#echo""""),
                    decision("type", """"ref": 1, "text": "{self.passwordx}""""),
                    decision("done", """"summary": "ok""""),
                )
            browser.selectorTexts["#echo"] = "Your password is $password"

            execute(llm)

            browser.actions.first() shouldBe "fill 2=$password"
            llm.requests shouldHaveSize 4
            llm.requests.forEach { request ->
                request.system shouldNotContain password
                request.messages.forEach { it.content shouldNotContain password }
            }
            llm.userTurn(1) shouldContain "value=\"{self.password}\""
            llm.userTurn(2) shouldContain "Your password is {self.password}"
            evidence.stepList.forEach { step ->
                listOfNotNull(step.action, step.detail, step.llmReason).forEach { it shouldNotContain password }
            }
        }

    @Test
    fun `an invalid decision is fed back and the model can recover`() =
        runTest {
            val llm = scripted(decision("click"), decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""))

            val outcome = execute(llm)

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.stepsTaken shouldBe 3
            llm.userTurn(1) shouldContain "invalid decision -> INVALID: Tool 'click' needs 'ref'"
            evidence.stepList.first().action shouldBe "invalid decision"
            evidence.stepList.first().status shouldBe StepStatus.FAILED
            browser.actions shouldContainExactly listOf("click 3")
        }

    @Test
    fun `two invalid decisions in a row fail the step`() =
        runTest {
            val llm = scripted(decision("execute_js", """"text": "x""""), decision("hover", """"ref": 1"""))

            val outcome = execute(llm)

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.INVALID_DECISION
            outcome.stepsTaken shouldBe 2
            outcome.summary shouldContain "Unknown tool 'hover'"
            llm.requests shouldHaveSize 2
            browser.actions shouldHaveSize 0
        }

    @Test
    fun `an element that is not on the page is rejected before the browser is touched`() =
        runTest {
            val llm = scripted(decision("click", """"ref": 99"""), decision("done", """"summary": "ok""""))

            execute(llm)

            browser.actions shouldHaveSize 0
            llm.userTurn(1) shouldContain "Element [99] is not on the current page"
        }

    @Test
    fun `the agent cannot navigate to another host, only within the site under test`() =
        runTest {
            val llm =
                scripted(
                    decision("navigate", """"url": "https://portal.example/register""""),
                    decision("navigate", """"url": "https://STAGING.portal.test/tickets""""),
                    decision("navigate", """"url": "/announcements""""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            browser.actions shouldContainExactly listOf("navigate https://STAGING.portal.test/tickets", "navigate /announcements")
            llm.userTurn(1) shouldContain
                "INVALID: Only pages of the site under test can be opened. Use a path such as /tickets or an absolute URL on staging.portal.test."
            evidence.stepList.first().status shouldBe StepStatus.FAILED
        }

    @Test
    fun `a frame of another site is read but never used, one of the site is`() =
        runTest {
            fun field(ref: Int) = PageElement(ref, "textbox", "Password", "input", null, "", true)
            val own = FrameView("Sign in", listOf(field(1)), "ours", address = "https://staging.portal.test/widget?f={a|b}")
            val other = FrameView("Chat", listOf(field(2)), "Type your password here", address = "https://chat.example/box")
            browser.snapshotProvider = {
                PageSnapshot("https://staging.portal.test/login", "Login", emptyList(), "Login", frames = listOf(own, other))
            }
            val llm =
                scripted(
                    decision("type", """"ref": 2, "text": "{self.password}""""),
                    decision("click", """"ref": 1"""),
                    decision("fill_form", """"fields": [{"ref": 2, "text": "x"}]"""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm).run { "$status $summary" } shouldBe "SUCCEEDED ok"

            browser.actions shouldContainExactly listOf("click 1")
            llm.userTurn(0) shouldContain "Inside the frame \"Chat\" (chat.example):"
            llm.userTurn(1) shouldContain
                "Element [2] is inside a frame of another site (chat.example), where nothing may be clicked or typed."
            llm.userTurn(3) shouldContain "chat.example has to be added to allowed_hosts"
        }

    @Test
    fun `new text in the site's own frame is progress and is told, in another site's it is not`() =
        runTest {
            suspend fun paging(address: String): Pair<ActionStatus, String> {
                var part = 0
                browser.onAction = { if (it.startsWith("click")) part++ }
                browser.snapshotProvider = {
                    val next = PageElement(1, "button", "Next", "button", null, null, true)
                    PageSnapshot(
                        "https://staging.portal.test/book",
                        "Book",
                        listOf(next),
                        "Book",
                        frames = listOf(FrameView("Pages", emptyList(), "Part $part", address = address)),
                    )
                }
                val clicks = List(4) { decision("click", """"ref": 1""") }
                val llm = scripted(*clicks.toTypedArray(), decision("done", """"summary": "ok""""))
                return execute(llm).status to llm.userTurn(1)
            }

            val (own, told) = paging("https://staging.portal.test/pages")
            own shouldBe ActionStatus.SUCCEEDED
            told shouldContain "New text: Part 1"
            val (other, untold) = paging("https://ads.example/box")
            other shouldBe ActionStatus.FAILED
            untold shouldNotContain "New text: Part"
        }

    @Test
    fun `an address outside the test team is never typed`() =
        runTest {
            val llm =
                scripted(
                    decision("type", """"ref": 1, "text": "ceo@company.example""""),
                    decision("type", """"ref": 1, "text": "{self.email}""""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            browser.actions.none { "company.example" in it } shouldBe true
            llm.userTurn(1) shouldContain "INVALID: Only e-mail addresses and phone numbers of the test team can be typed"
        }

    @Test
    fun `press takes a key or a shortcut, never text, so an outside address cannot be typed one key at a time`() =
        runTest {
            val llm =
                scripted(
                    decision("press", """"ref": 1, "key": "c""""),
                    decision("press", """"ref": 1, "key": "Enter""""),
                    decision("press", """"ref": 1, "key": "Shift+@""""),
                    decision("press", """"ref": 1, "key": "Control+A""""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            browser.actions shouldContainExactly listOf("press 1=Enter", "press 1=Control+A")
            llm.userTurn(1) shouldContain "INVALID: press takes a named key"
            llm.userTurn(3) shouldContain "INVALID: press takes a named key"
        }

    @Test
    fun `on a blank page the site's own pages open by path or by address`() =
        runTest {
            browser.url = "about:blank"
            val llm =
                scripted(
                    decision("navigate", """"url": "https://staging.portal.test/login""""),
                    decision("navigate", """"url": "/login""""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm)

            browser.actions shouldContainExactly listOf("navigate https://staging.portal.test/login", "navigate /login")
        }

    @Test
    fun `a protocol-relative address is another host, not a path, and is refused`() =
        runTest {
            val llm =
                scripted(
                    decision("navigate", """"url": "//portal.example/register""""),
                    decision("click", """"ref": 3"""),
                    decision("navigate", """"url": "/\\portal.example/register""""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm)

            browser.actions shouldContainExactly listOf("click 3")
            llm.userTurn(1) shouldContain "'url' must be a path starting with '/' (e.g. /tickets) or an absolute http(s) URL"
            llm.userTurn(3) shouldContain "INVALID: Only pages of the site under test can be opened."
        }

    @Test
    fun `a page a click took to another host is brought back before the model sees it`() =
        runTest {
            browser.onAction = { action -> if (action == "click 3") browser.url = "https://portal.example/landing" }
            val llm = scripted(decision("click", """"ref": 3"""), decision("done", """"summary": "ok""""))

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            browser.actions shouldContainExactly listOf("click 3", "navigate https://staging.portal.test/login")
            llm.requests shouldHaveSize 2
            llm.userTurn(1) shouldContain
                "The page left the site under test for portal.example; it was brought back to https://staging.portal.test/login."
        }

    @Test
    fun `a page that keeps leaving the site ends the task with off_site, never shown to the model`() =
        runTest {
            browser.snapshotProvider = { PageSnapshot("https://sso.portal.example/login", "Sign in", emptyList(), "Sign in") }
            val llm = scripted(decision("done", """"summary": "ok""""))

            val outcome = execute(llm)

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.OFF_SITE
            outcome.summary shouldContain "If sso.portal.example is the site's own sign-in or mail, add it to allowed_hosts"
            llm.requests shouldHaveSize 0
        }

    @Test
    fun `a host the owner allowed can be opened and is not left`() =
        runTest {
            val allowed = AgentTestData.runtime(browser, identity, siteHosts = setOf("staging.portal.test", "sso.portal.example"))
            val llm =
                scripted(
                    decision("navigate", """"url": "https://sso.portal.example/login""""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm, target = allowed).status shouldBe ActionStatus.SUCCEEDED

            browser.actions shouldContainExactly listOf("navigate https://sso.portal.example/login")
        }

    @Test
    fun `an unknown placeholder is reported to the model instead of being typed`() =
        runTest {
            val llm = scripted(decision("type", """"ref": 1, "text": "{self.salary}""""), decision("done", """"summary": "ok""""))

            val outcome = execute(llm)

            outcome.status shouldBe ActionStatus.SUCCEEDED
            browser.actions shouldHaveSize 0
            llm.userTurn(1) shouldContain "INVALID: Unknown placeholder {self.salary}."
        }

    @Test
    fun `repeating the same action is stopped as a loop and the repeat is not executed`() =
        runTest {
            val click = decision("click", """"ref": 3""")

            val outcome = execute(scripted(click, click, click))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.LOOP_DETECTED
            outcome.stepsTaken shouldBe 3
            browser.actions shouldContainExactly listOf("click 3", "click 3")
            evidence.stepList.last().status shouldBe StepStatus.FAILED
            artifactsOf(ArtifactType.A11Y).last().stepId shouldBe evidence.stepList.last().stepId
        }

    @Test
    fun `clicking the same place on pages that change is progress, not a loop`() =
        runTest {
            var page = 1
            browser.onAction = { action -> if (action == "click 3") browser.url = "https://staging.portal.test/tickets?page=${++page}" }
            val next = decision("click", """"ref": 3""")

            val outcome = execute(scripted(next, next, next, next, decision("done", """"summary": "ok"""")))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            browser.actions shouldContainExactly List(4) { "click 3" }
        }

    @Test
    fun `waiting for the same text again and again is a loop too`() =
        runTest {
            val wait = decision("wait_text", """"text": "Sabah 10:00", "timeout_s": 5""")

            val outcome = execute(scripted(wait, wait, wait))

            outcome.failureReason shouldBe FailureReason.LOOP_DETECTED
        }

    @Test
    fun `the step limit ends a task that never finishes`() =
        runTest {
            val llm = scripted(decision("click", """"ref": 1"""), decision("click", """"ref": 3"""), decision("click", """"ref": 1"""))

            val outcome = execute(llm, maxSteps = 3)

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.STEP_LIMIT
            outcome.stepsTaken shouldBe 3
            llm.requests shouldHaveSize 3
            llm.userTurn(2) shouldContain "Decision 3 of at most 3."
            artifactsOf(ArtifactType.A11Y).last().stepId shouldBe evidence.stepList.last().stepId
        }

    @Test
    fun `a budget of zero decisions fails without asking the model`() =
        runTest {
            val llm = scripted()

            val outcome = execute(llm, maxSteps = 0)

            outcome.failureReason shouldBe FailureReason.STEP_LIMIT
            llm.requests shouldHaveSize 0
            evidence.stepList.single().action shouldBe "step limit"
        }

    @Test
    fun `a permission refusal is the expected blocked outcome`() =
        runTest {
            val outcome =
                execute(scripted(decision("report_problem", """"kind": "permission_denied", "note": "Approve düyməsi yoxdur"""")))

            outcome shouldBe
                ActionOutcome(
                    ActionStatus.BLOCKED,
                    "Approve düyməsi yoxdur",
                    failureReason = FailureReason.PERMISSION_DENIED,
                    stepsTaken = 1,
                )
            evidence.stepList.single().status shouldBe StepStatus.BLOCKED
        }

    @Test
    fun `any other reported problem fails the step`() =
        runTest {
            val outcome = execute(scripted(decision("report_problem", """"kind": "bug", "note": "500 xətası"""")))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.PROBLEM_REPORTED
            outcome.summary shouldBe "bug: 500 xətası"
        }

    @Test
    fun `done with success false fails with the model's summary`() =
        runTest {
            val outcome = execute(scripted(decision("done", """"summary": "Ticket tapılmadı", "success": false""")))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.PROBLEM_REPORTED
            outcome.summary shouldBe "Ticket tapılmadı"
            runtime.variables[AgentVariableKeys.LAST_OBJECT_ID].shouldBeNull()
        }

    @Test
    fun `three failed browser actions in a row fail the step`() =
        runTest {
            browser.failOn = { it.startsWith("click") }
            val llm = scripted(decision("click", """"ref": 1"""), decision("click", """"ref": 3"""), decision("click", """"ref": 4"""))

            val outcome = execute(llm)

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.BROWSER_ERROR
            outcome.summary shouldContain "3 failed actions in a row"
            llm.userTurn(1) shouldContain "ERROR: scripted failure: click 1"
            evidence.stepList.map { it.status } shouldContainExactly List(3) { StepStatus.ERROR }
            artifactsOf(ArtifactType.A11Y) shouldHaveSize 3
        }

    @Test
    fun `a successful action resets the browser error streak`() =
        runTest {
            browser.failOn = { it.startsWith("click") }
            val llm =
                scripted(
                    decision("click", """"ref": 1"""),
                    decision("click", """"ref": 3"""),
                    decision("navigate", """"url": "/""""),
                    decision("click", """"ref": 4"""),
                    decision("click", """"ref": 1"""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `a page that cannot be read counts as a failed action`() =
        runTest {
            browser.snapshotProvider = { throw BrowserActionException("page crashed") }
            val llm = scripted()

            val outcome = execute(llm)

            outcome.failureReason shouldBe FailureReason.BROWSER_ERROR
            outcome.stepsTaken shouldBe 0
            llm.requests shouldHaveSize 0
            evidence.stepList.map { it.action } shouldContainExactly List(3) { "snapshot" }
        }

    @Test
    fun `an empty page is given time to draw before the model sees it`() =
        runTest {
            val full = browser.snapshotProvider
            var reads = 0
            browser.snapshotProvider = {
                reads++
                if (reads <= 3) PageSnapshot(url = browser.url, title = "", elements = emptyList(), visibleText = "") else full()
            }
            val llm = scripted(decision("done", """"summary": "ok""""))

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            reads shouldBe 4
            llm.userTurn(0) shouldContain "Xoş gəlmisiniz"
        }

    @Test
    fun `a page that stays empty is shown to the model as it is`() =
        runTest {
            browser.snapshotProvider = { PageSnapshot(url = browser.url, title = "", elements = emptyList(), visibleText = "") }
            val llm = scripted(decision("done", """"summary": "boş""""))

            val before = testScheduler.currentTime
            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            (testScheduler.currentTime - before).milliseconds shouldBe DefaultAgentLoop.PAGE_SETTLE_TIMEOUT
            llm.userTurn(0) shouldContain "Elements:"
            llm.userTurn(0) shouldNotContain "Xoş gəlmisiniz"
        }

    @Test
    fun `a page that opened and stayed blank is recorded with the request that failed, and told to the AI`() =
        runTest {
            val full = browser.snapshotProvider
            var blank = false
            browser.onAction = {
                blank = it == "navigate /settings"
                val failed =
                    if (blank) {
                        listOf(
                            "GET /assets/app.js -> net::ERR_NETWORK_CHANGED",
                            "GET /old -> net::ERR_ABORTED",
                        )
                    } else {
                        emptyList()
                    }
                browser.pageHealth = PageHealth(emptyList(), failed, emptyList())
            }
            browser.snapshotProvider = { if (blank) PageSnapshot("https://staging.example.test/settings", "", emptyList(), "") else full() }
            val llm =
                scripted(
                    decision("navigate", """"url": "/settings""""),
                    decision("navigate", """"url": "/login""""),
                    decision("done", """"summary": "ok""""),
                )

            val outcome = execute(llm)

            val told =
                "the page /settings is blank: no text and no element to use; failed: GET /assets/app.js -> net::ERR_NETWORK_CHANGED"
            outcome.pageErrors shouldBe listOf(told)
            evidence.stepList.single { it.action == DefaultAgentLoop.BLANK_PAGE_ACTION }.let { it.status to it.detail } shouldBe
                (StepStatus.SKIPPED to told)
            llm.userTurn(1) shouldContain "OK: opened /settings."
            llm.userTurn(1) shouldContain "But $told."
        }

    @Test
    fun `a request the site broke on after an action is told to the AI once, a page it turned down too`() =
        runTest {
            browser.onAction = {
                browser.pageHealth =
                    PageHealth(
                        emptyList(),
                        listOf("POST /password -> 403", "GET /api/menu -> 500", "GET /icon.png -> 404"),
                        emptyList(),
                        lastPage = PageAnswer("POST", "/password", 403, byAddress = false),
                    )
            }
            val llm =
                scripted(decision("click", """"ref": 3"""), decision("click", """"ref": 2"""), decision("done", """"summary": "ok""""))

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            val told = "The site did not serve this as it should: POST /password answered 403 | GET /api/menu -> 500."
            llm.userTurn(1) shouldContain told
            llm.userTurn(2).split(told).size shouldBe 2
        }

    @Test
    fun `the option a list really chose is named, not only the one asked for`() =
        runTest {
            browser.chosenOption = { if (it == "auditor") "Auditor (observer)" else it }
            val llm =
                scripted(
                    decision("select", """"ref": 4, "option": "auditor""""),
                    decision("select", """"ref": 4, "option": "IT""""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm)

            llm.userTurn(1) shouldContain "OK: selected \"Auditor (observer)\", the option that fits \"auditor\"."
            llm.userTurn(2) shouldContain "OK: selected \"IT\"."
        }

    @Test
    fun `a page that says it is loading is given time, but only once when it always says so`() =
        runTest {
            val full = browser.snapshotProvider
            browser.snapshotProvider = { full().copy(visibleText = "Loading…\nMenyu") }
            val llm = scripted(decision("read_text", """"selector": "#status""""), decision("done", """"summary": "ok""""))

            val before = testScheduler.currentTime
            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            (testScheduler.currentTime - before).milliseconds shouldBeLessThan DefaultAgentLoop.PAGE_SETTLE_TIMEOUT * 2
            llm.userTurn(0) shouldContain "Menyu"
        }

    @Test
    fun `a blank tab is shown at once, since it never draws anything`() =
        runTest {
            browser.url = "about:blank"
            browser.snapshotProvider = { PageSnapshot(url = "about:blank", title = "", elements = emptyList(), visibleText = "") }
            val llm = scripted(decision("done", """"summary": "boş""""))

            val before = testScheduler.currentTime
            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            (testScheduler.currentTime - before) shouldBe 0
            llm.userTurn(0) shouldContain "about:blank"
        }

    @Test
    fun `read_text and wait_text report what they observed without failing the task`() =
        runTest {
            browser.selectorTexts["#status"] = "  In progress\n"
            browser.visibleTexts += "Hazır"
            val llm =
                scripted(
                    decision("read_text", """"selector": "#status""""),
                    decision("read_text", """"selector": "#missing""""),
                    decision("wait_text", """"text": "Hazır""""),
                    decision("wait_text", """"text": "Yox", "timeout_s": 3"""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            val lastTurn = llm.userTurn(4)
            lastTurn shouldContain "OK: text is \"In progress\"."
            lastTurn shouldContain "No element matches #missing."
            lastTurn shouldContain "OK: \"Hazır\" is visible."
            lastTurn shouldContain "\"Yox\" did not appear within 3s."
            evidence.stepList.map { it.status }.take(4) shouldContainExactly
                listOf(StepStatus.PASSED, StepStatus.FAILED, StepStatus.PASSED, StepStatus.FAILED)
        }

    @Test
    fun `wait_text says when the text stands only inside longer words, and exact asks for the words themselves`() =
        runTest {
            browser.insideWords += "Ad boş ola bilməz"
            val llm =
                scripted(
                    decision("wait_text", """"text": "Ad boş ola bilməz""""),
                    decision("wait_text", """"text": "Ad boş ola bilməz", "exact": true, "timeout_s": 3"""),
                    decision("done", """"summary": "ok""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            val lastTurn = llm.userTurn(2)
            lastTurn shouldContain "\"Ad boş ola bilməz\" is visible. But it stands only inside longer words"
            lastTurn shouldContain "use wait_text with exact=true"
            lastTurn shouldContain "wait_text \"Ad boş ola bilməz\" exact 3s"
            lastTurn shouldContain "\"Ad boş ola bilməz\" did not appear within 3s."
        }

    @Test
    fun `get_email_code stores the code and the model types it through a placeholder`() =
        runTest {
            verification.sendCode(identity.email, "654321")
            val llm =
                scripted(
                    decision("get_email_code"),
                    decision("type", """"ref": 5, "text": "{vars.email_code}", "submit": true"""),
                    decision("done", """"summary": "verified""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            runtime.variables[AgentVariableKeys.EMAIL_CODE] shouldBe "654321"
            browser.actions shouldContainExactly listOf("fill 5=654321 +submit")
            llm.userTurn(1) shouldContain "verification code stored; type {vars.email_code} to enter it."
            llm.userTurn(1) shouldContain "{vars.email_code}"
            llm.requests.forEach { request -> request.messages.single().content shouldNotContain "654321" }
            verification.calls.single().first shouldBe identity.email
        }

    @Test
    fun `an e-mail without a code or an unexpected mail error is a failed action the model can react to`() =
        runTest {
            var calls = 0
            val odd =
                object : AwaitVerificationUseCase {
                    override suspend fun await(
                        to: String,
                        since: Instant,
                        purpose: MailPurpose,
                        timeout: Duration,
                        pollInterval: Duration,
                    ): VerificationCode {
                        calls++
                        if (calls == 1) return VerificationCode(null, URI("https://x/confirm"), "m1")
                        throw PetekException("Mailpit is unreachable")
                    }
                }
            val llm = scripted(decision("get_email_code"), decision("get_email_code"), decision("done", """"summary": "ok""""))

            val outcome = execute(llm, mail = odd)

            outcome.status shouldBe ActionStatus.SUCCEEDED
            llm.userTurn(2) shouldContain "ERROR: the newest verification e-mail contains no code."
            llm.userTurn(2) shouldContain "ERROR: Mailpit is unreachable"
            evidence.stepList.take(2).map { it.status } shouldContainExactly listOf(StepStatus.ERROR, StepStatus.ERROR)
        }

    @Test
    fun `a missing verification e-mail fails the step with mail_timeout`() =
        runTest {
            val outcome = execute(scripted(decision("get_email_code")))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.MAIL_TIMEOUT
            currentTime shouldBe 60_000
        }

    @Test
    fun `an unreachable test inbox ends the step with mail_unavailable, an environment error`() =
        runTest {
            val unreachable =
                object : AwaitVerificationUseCase {
                    override suspend fun await(
                        to: String,
                        since: Instant,
                        purpose: MailPurpose,
                        timeout: Duration,
                        pollInterval: Duration,
                    ): VerificationCode {
                        delay(timeout)
                        throw MailboxException("Mailpit at http://127.0.0.1:8025: search failed (ConnectException: Connection refused)")
                    }
                }
            val llm = scripted(decision("get_email_code"))

            val outcome = execute(llm, mail = unreachable)

            outcome.status shouldBe ActionStatus.ERROR
            outcome.failureReason shouldBe FailureReason.MAIL_UNAVAILABLE
            outcome.summary shouldBe
                "Test inbox unreachable: Mailpit at http://127.0.0.1:8025: search failed (ConnectException: Connection refused)"
            outcome.stepsTaken shouldBe 1
            llm.requests shouldHaveSize 1
            val step = evidence.stepList.single()
            step.action shouldBe "get_email_code"
            step.status shouldBe StepStatus.ERROR
            step.detail!! shouldContain "outcome: ERROR mail_unavailable: Test inbox unreachable"
            artifactsOf(ArtifactType.SCREENSHOT) shouldHaveSize 1
            artifactsOf(ArtifactType.A11Y) shouldHaveSize 1
            runtime.variables[AgentVariableKeys.EMAIL_CODE].shouldBeNull()
        }

    @Test
    fun `get_phone_code stores the phone code and the model types it through a placeholder`() =
        runTest {
            oracle.otps[identity.phone] = "482913"
            val llm =
                scripted(
                    decision("get_phone_code"),
                    decision("type", """"ref": 5, "text": "{vars.phone_code}", "submit": true"""),
                    decision("done", """"summary": "phone verified""""),
                )

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            runtime.variables[AgentVariableKeys.PHONE_CODE] shouldBe "482913"
            browser.actions shouldContainExactly listOf("fill 5=482913 +submit")
            llm.userTurn(1) shouldContain "1. get_phone_code -> OK: phone code stored; type {vars.phone_code} to enter it."
            llm.userTurn(1) shouldContain "{vars.phone_code}"
            llm.requests.forEach { request -> request.messages.single().content shouldNotContain "482913" }
            evidence.stepList.first().action shouldBe "get_phone_code"
            evidence.stepList.first().status shouldBe StepStatus.PASSED
            // The code was there at once; only the typed code's own request was given a moment to be sent.
            currentTime shouldBe QUIET_MS
        }

    @Test
    fun `get_phone_code waits a few seconds for a code the site has not published yet`() =
        runTest {
            val counting = CountingOracle(oracle)
            launch {
                delay(1500.milliseconds)
                oracle.otps[identity.phone] = " 604418 "
            }
            val llm = scripted(decision("get_phone_code"), decision("done", """"summary": "ok""""))

            execute(llm, testApi = counting).status shouldBe ActionStatus.SUCCEEDED

            runtime.variables[AgentVariableKeys.PHONE_CODE] shouldBe "604418"
            counting.otpLookups shouldBe List(3) { identity.phone }
            currentTime shouldBe 2_000
        }

    @Test
    fun `without a phone code after a few seconds the model is told so and can react`() =
        runTest {
            val counting = CountingOracle(oracle)
            val llm =
                scripted(
                    decision("get_phone_code"),
                    decision("report_problem", """"kind": "blocked", "note": "Telefon kodu gəlmədi""""),
                )

            val outcome = execute(llm, testApi = counting)

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.PROBLEM_REPORTED
            llm.userTurn(1) shouldContain
                "get_phone_code -> No phone code has been sent to your phone yet (the test API was asked 5 times)."
            counting.otpLookups shouldHaveSize DefaultAgentLoop.PHONE_CODE_ATTEMPTS
            currentTime shouldBe 4_000
            evidence.stepList.first().status shouldBe StepStatus.FAILED
            runtime.variables[AgentVariableKeys.PHONE_CODE].shouldBeNull()
        }

    @Test
    fun `a run without the test API tells the model the phone code is unavailable`() =
        runTest {
            val noTestApi = CountingOracle(FakeTargetOracle(isAvailable = false))
            val llm = scripted(decision("get_phone_code"), decision("done", """"summary": "stuck", "success": false"""))

            execute(llm, testApi = noTestApi)

            llm.userTurn(1) shouldContain
                "get_phone_code -> Phone code unavailable: this run has no access to the site's test API, the only source of phone codes."
            noTestApi.otpLookups shouldHaveSize 0
            evidence.stepList.first().status shouldBe StepStatus.FAILED
            currentTime shouldBe 0
        }

    @Test
    fun `a failing test API makes the phone code unavailable instead of crashing the step`() =
        runTest {
            val failing = CountingOracle(oracle, OracleException("GET /test/otp/%2B994501000004 answered HTTP 500"))
            oracle.otps[identity.phone] = "111111"
            val llm = scripted(decision("get_phone_code"), decision("done", """"summary": "stuck", "success": false"""))

            execute(llm, testApi = failing)

            llm.userTurn(1) shouldContain "get_phone_code -> ERROR: phone code unavailable: GET /test/otp/%2B994501000004 answered HTTP 500"
            failing.otpLookups shouldHaveSize DefaultAgentLoop.PHONE_CODE_ATTEMPTS
            evidence.stepList.first().status shouldBe StepStatus.ERROR
            runtime.variables[AgentVariableKeys.PHONE_CODE].shouldBeNull()
        }

    @Test
    fun `a test API that recovers within the retries still delivers the phone code`() =
        runTest {
            val flaky = CountingOracle(oracle, OracleException("GET /test/otp timed out"), failures = 1)
            oracle.otps[identity.phone] = "777000"
            val llm = scripted(decision("get_phone_code"), decision("done", """"summary": "ok""""))

            execute(llm, testApi = flaky).status shouldBe ActionStatus.SUCCEEDED

            runtime.variables[AgentVariableKeys.PHONE_CODE] shouldBe "777000"
            llm.userTurn(1) shouldContain "OK: phone code stored"
            flaky.otpLookups shouldHaveSize 2
            currentTime shouldBe 1_000
        }

    @Test
    fun `an unavailable LLM ends the step at once with an error`() =
        runTest {
            val llm = ScriptedLlmClient { throw LlmException.Unavailable("the AI tool is not logged in") }

            val outcome = execute(llm)

            outcome.status shouldBe ActionStatus.ERROR
            outcome.failureReason shouldBe FailureReason.LLM_UNAVAILABLE
            outcome.summary shouldContain "the AI tool is not logged in"
            outcome.stepsTaken shouldBe 0
            llm.requests shouldHaveSize 1
            evidence.stepList.single().status shouldBe StepStatus.ERROR
            artifactsOf(ArtifactType.SCREENSHOT) shouldHaveSize 1
            artifactsOf(ArtifactType.A11Y) shouldHaveSize 1
        }

    @Test
    fun `retry-exhausted transient LLM failures are not retried again`() =
        runTest {
            val llm = ScriptedLlmClient { throw LlmException.Transient("overloaded") }

            val outcome = execute(llm)

            outcome.failureReason shouldBe FailureReason.LLM_UNAVAILABLE
            llm.requests shouldHaveSize 1
        }

    @Test
    fun `an answer that does not match the schema counts as an invalid decision`() =
        runTest {
            var calls = 0
            val llm =
                ScriptedLlmClient {
                    calls++
                    if (calls == 1) throw LlmException.InvalidOutput("not JSON", raw = "hmm")
                    Json.parseToJsonElement(decision("done", """"summary": "ok"""")).jsonObject
                }

            val outcome = execute(llm)

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.stepsTaken shouldBe 2
            llm.userTurn(1) shouldContain "INVALID: Your answer was not a JSON object matching the schema"
        }

    @Test
    fun `the whole task is bounded by the step timeout`() =
        runTest {
            var ref = 0
            val llm =
                ScriptedLlmClient {
                    delay(40.seconds)
                    ref = if (ref == 1) 3 else 1
                    Json.parseToJsonElement(decision("click", """"ref": $ref""")).jsonObject
                }

            val outcome = execute(llm, timeout = 90.seconds)

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.TIMEOUT
            outcome.stepsTaken shouldBe 2
            currentTime shouldBe 90_000
            evidence.stepList.last().action shouldBe "timeout"
            artifactsOf(ArtifactType.A11Y).last().stepId shouldBe evidence.stepList.last().stepId
        }

    @Test
    fun `a task finished just before the timeout keeps its outcome while its evidence is still being captured`() =
        runTest {
            val slowCamera =
                object : BrowserSession by browser {
                    override suspend fun screenshot(): ByteArray {
                        delay(5.seconds)
                        return browser.screenshot()
                    }
                }
            val llm =
                scripted(decision("done", """"summary": "Elan yaradıldı", "object_id": "a7""""), before = {
                    delay(58.seconds)
                })

            val outcome = execute(llm, timeout = 60.seconds, target = AgentTestData.runtime(slowCamera, identity))

            outcome shouldBe ActionOutcome(ActionStatus.SUCCEEDED, "Elan yaradıldı", objectId = "a7", stepsTaken = 1)
            currentTime shouldBe 60_000
            evidence.stepList.map { it.action } shouldContainExactly listOf("done success=true \"Elan yaradıldı\" object_id=a7")
        }

    @Test
    fun `a password that a GET form put into the page URL is redacted too`() =
        runTest {
            val encoded = URLEncoder.encode(password, StandardCharsets.UTF_8)
            encoded shouldNotBe password
            browser.url = "https://staging.portal.test/login?email=x&password=$encoded"
            val llm = scripted(decision("read_text", """"selector": "#echo""""), decision("done", """"summary": "ok""""))
            browser.selectorTexts["#echo"] = "query: password=$encoded"

            execute(llm)

            llm.requests.forEach { request -> request.messages.single().content shouldNotContain encoded }
            llm.userTurn(0) shouldContain "password={self.password}"
            llm.userTurn(1) shouldContain "query: password={self.password}"
            evidence.stepList.forEach { step -> listOfNotNull(step.action, step.detail).forEach { it shouldNotContain encoded } }
        }

    @Test
    fun `every request carries the same cacheable system prompt, the schema and an agent label`() =
        runTest {
            val llm =
                scripted(decision("click", """"ref": 3"""), decision("click", """"ref": 1"""), decision("done", """"summary": "ok""""))

            execute(llm)

            llm.requests.map { it.system }.distinct() shouldHaveSize 1
            llm.requests.map { it.label }.distinct() shouldContainExactly listOf("a04/announce")
            llm.requests.forEach { it.responseSchema shouldBe protocol.responseSchema() }
            llm.userTurn(2) shouldContain "1. click [3] \"Daxil ol\" -> OK: clicked."
            llm.userTurn(2) shouldContain "2. click [1] \"E-poçt\" -> OK: clicked."
            llm.userTurn(0) shouldContain "Task: Daxil ol və elan yarat"
        }

    @Test
    fun `one loop serves concurrent agents without mixing their state`() =
        runTest {
            val otherBrowser = loginPage(FakeBrowserSession("a05", clock))
            val other = AgentTestData.runtime(otherBrowser, AgentTestData.salesEmployee)
            val scripts =
                mapOf(
                    "a04/announce" to ArrayDeque(listOf(decision("click", """"ref": 1"""), decision("done", """"summary": "a04 done""""))),
                    "a05/announce" to ArrayDeque(listOf(decision("click", """"ref": 3"""), decision("done", """"summary": "a05 done""""))),
                )
            val llm =
                ScriptedLlmClient { request ->
                    delay(10.milliseconds)
                    val next = synchronized(scripts) { scripts.getValue(request.label).removeFirst() }
                    Json.parseToJsonElement(next).jsonObject
                }
            val shared = loop(llm)
            val step = AgentTestData.step()

            val first = async { shared.execute(runtime, "task", step) }
            val second = async { shared.execute(other, "task", step) }

            first.await().summary shouldBe "a04 done"
            second.await().summary shouldBe "a05 done"
            browser.actions shouldContainExactly listOf("click 1")
            otherBrowser.actions shouldContainExactly listOf("click 3")
            evidence.stepList.groupBy { it.agentId }.mapValues { it.value.size } shouldBe
                mapOf(identity.agentId to 2, AgentTestData.salesEmployee.agentId to 2)
        }

    @Test
    fun `an invalid decision without a reason is recorded without one`() =
        runTest {
            val invalid: JsonObject = Json.parseToJsonElement("""{"tool": "click", "ref": 1}""").jsonObject
            var calls = 0
            val llm =
                ScriptedLlmClient {
                    calls++
                    if (calls == 1) invalid else Json.parseToJsonElement(decision("done", """"summary": "ok"""")).jsonObject
                }

            execute(llm).status shouldBe ActionStatus.SUCCEEDED
            evidence.stepList
                .first()
                .llmReason
                .shouldBeNull()
        }

    /** A list of 400 rows; [last] is the name of its very last button. */
    private fun longPage(last: () -> String = { "Row 400" }) {
        browser.snapshotProvider = {
            PageSnapshot(
                url = "https://staging.portal.test/leaves",
                title = "Leaves",
                elements = (1..400).map { PageElement(it, "button", if (it == 400) last() else "Row $it", "button", null, null, true) },
                visibleText = "Leaves",
            )
        }
    }

    @Test
    fun `find_element lists an element a long page left out, and the next decision can click it`() =
        runTest {
            longPage()
            val llm = scripted(decision("find_element", "\"text\": \"row 250\""), decision("click", "\"ref\": 250"), DONE_ANSWER)

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            llm.userTurn(0) shouldNotContain "[250]"
            llm.userTurn(1) shouldContain "[250] button \"Row 250\""
            llm.userTurn(1) shouldContain "OK: 1 matching, shown in the Elements list now."
            browser.actions shouldContainExactly listOf("click 250")
        }

    /** A page whose text needs five parts, with the error at its very end. */
    private fun longText() {
        browser.snapshotProvider = {
            PageSnapshot(
                url = "https://staging.portal.test/audit",
                title = "Audit",
                elements = listOf(PageElement(1, "button", "Refresh", "button", null, null, true)),
                visibleText = "x".repeat(18_900) + "\nError: payroll was not saved",
            )
        }
    }

    @Test
    fun `read_page shows a long page part by part, down to an error at its very end`() =
        runTest {
            longText()
            val read = decision("read_page")
            val llm = scripted(read, read, read, read, DONE_ANSWER)

            execute(llm).status shouldBe ActionStatus.SUCCEEDED

            llm.userTurn(0) shouldContain "4000 of 18929 characters shown"
            (0..3).forEach { llm.userTurn(it) shouldNotContain "payroll was not saved" }
            llm.userTurn(4) shouldContain "Error: payroll was not saved"
            llm.userTurn(4) shouldContain "OK: part 5 of 5 of the page's text is shown now."
            browser.actions.shouldBeEmpty()
        }

    @Test
    fun `an action on the page goes back to the first part, and reading round and round is a loop`() =
        runTest {
            longText()
            val llm = scripted(decision("read_page"), decision("click", "\"ref\": 1"), DONE_ANSWER)
            execute(llm)

            llm.userTurn(1) shouldContain "Visible text (part 2 of 5"
            llm.userTurn(2) shouldContain "Visible text:\n"

            val shortPage = scripted(decision("read_page"), decision("read_page"), decision("read_page"))
            browser.snapshotProvider = { PageSnapshot("https://staging.portal.test/a", "A", emptyList(), "short") }
            execute(shortPage).failureReason shouldBe FailureReason.LOOP_DETECTED
            shortPage.userTurn(1) shouldContain "OK: the whole text of the page is shown already."
        }

    @Test
    fun `every page a decision opened is timed with that decision, ids generalised and other sites left out`() =
        runTest {
            val timing = PageTiming(100, 300, 900, 700, 0.01)
            browser.openedPages +=
                listOf(
                    OpenedPage.Loaded("https://staging.portal.test/tickets/17?token=abc", timing),
                    OpenedPage.ScreenChanged("https://staging.portal.test/app#/orders/5", 640),
                    OpenedPage.Loaded("https://pay.other.test/checkout", timing),
                )

            execute(scripted(decision("click", "\"ref\": 3"), DONE_ANSWER)).status shouldBe ActionStatus.SUCCEEDED

            evidence.pageTimingList.map { listOf(it.page, it.device, it.loadMs, it.screenMs) } shouldContainExactly
                listOf(listOf("/tickets/{id}", null, 900L, null), listOf("/app/#/orders/{id}", null, null, 640L))
            evidence.pageTimingList.map { it.stepId }.toSet() shouldBe setOf(evidence.stepList.first().stepId)
        }

    @Test
    fun `pages that cannot be timed never fail the step`() =
        runTest {
            browser.openedPagesFailure = BrowserActionException("the page is gone")

            execute(scripted(decision("click", "\"ref\": 3"), DONE_ANSWER)).status shouldBe ActionStatus.SUCCEEDED

            evidence.pageTimingList.shouldBeEmpty()
        }

    @Test
    fun `a bot check is waited for without asking the model, and one that stays ends the step as such`() =
        runTest {
            val box = PageElement(1, "checkbox", "Verify you are human", "input", null, null, true)

            fun page(text: String) = PageSnapshot("https://staging.portal.test/", "Just a moment...", listOf(box), text)
            var looks = 0
            browser.snapshotProvider = { if (++looks < 5) page("Verify you are human") else page("Orders").copy(title = "Orders") }
            val passed = scripted(DONE_ANSWER)
            execute(passed).status shouldBe ActionStatus.SUCCEEDED
            passed.userTurn(0) shouldNotContain "Verify you are human by"

            browser.snapshotProvider = { page("Verify you are human") }
            val stuck = scripted()
            val outcome = execute(stuck)

            outcome.failureReason?.key shouldBe "bot_check"
            stuck.requests.size shouldBe 0
            browser.actions.shouldBeEmpty()
        }

    @Test
    fun `find_element and read_text wait for a page that is not drawn yet`() =
        runTest {
            var looks = 0
            val menu = PageElement(1, "link", "Menu", "a", null, null, true)
            val confirm = PageElement(2, "button", "Confirm", "button", null, null, true)
            browser.snapshotProvider = {
                // The first look is the decision's; the page draws the rest while the model thinks and a moment after.
                val drawn = ++looks > 3
                if (drawn) browser.selectorTexts["#total"] = "12"
                PageSnapshot("https://staging.portal.test/order", "Order", listOfNotNull(menu, confirm.takeIf { drawn }), "Order")
            }
            browser.observation = NetworkObservation(emptySet(), emptyList(), pendingCalls = 1)

            execute(scripted(decision("find_element", "\"text\": \"confirm\""), DONE_ANSWER)).status shouldBe ActionStatus.SUCCEEDED

            evidence.stepList
                .first()
                .detail
                .orEmpty() shouldContain "OK: 1 matching"

            looks = 0
            browser.selectorTexts.clear()
            execute(scripted(decision("read_text", "\"selector\": \"#total\""), DONE_ANSWER)).status shouldBe ActionStatus.SUCCEEDED
            evidence.stepList.count { "text is \"12\"" in it.detail.orEmpty() } shouldBe 1
        }

    @Test
    fun `looking for what is not there tells the model so, and doing it again and again is a loop`() =
        runTest {
            longPage()
            val find = decision("find_element", "\"text\": \"nowhere\"")

            val outcome = execute(scripted(find, find, find))

            outcome.failureReason shouldBe FailureReason.LOOP_DETECTED
            evidence.stepList
                .first()
                .detail
                .orEmpty() shouldContain "No element's name contains \"nowhere\"."
        }

    @Test
    fun `a change the model was not shown is progress for the loop detector`() =
        runTest {
            // Row 200 stands in the middle of the page, beyond what the prompt lists.
            browser.snapshotProvider = {
                PageSnapshot(
                    url = "https://staging.portal.test/leaves",
                    title = "Leaves",
                    elements =
                        (1..400).map {
                            PageElement(
                                it,
                                "button",
                                if (it ==
                                    200
                                ) {
                                    "Approved ${browser.actions.size}"
                                } else {
                                    "Row $it"
                                },
                                "button",
                                null,
                                null,
                                true,
                            )
                        },
                    visibleText = "Leaves",
                )
            }
            val click = decision("click", "\"ref\": 3")

            execute(scripted(click, click, click, click, DONE_ANSWER)).status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `with screenshots at the step's end only its last turn and turns that did not pass have one`() =
        runTest {
            val llm =
                scripted(
                    decision("click", "\"ref\": 3"),
                    decision("fill_form", "\"fields\": [{\"ref\": 1, \"text\": \"a\"}, {\"ref\": 5, \"text\": \"b\"}]"),
                    decision("read_text", "\"selector\": \"#missing\""),
                    DONE_ANSWER,
                )

            loop(llm, screenshots = ScreenshotPolicy.STEP_END).execute(runtime, "Daxil ol", AgentTestData.step()).status shouldBe
                ActionStatus.SUCCEEDED

            val shot = artifactsOf(ArtifactType.SCREENSHOT).map { it.stepId }
            evidence.stepList.filter { it.stepId in shot }.map { it.action } shouldContainExactly
                listOf("read_text #missing", evidence.stepList.last().action)
        }

    @Test
    fun `at the failures level a passing step keeps one screenshot and one page tree, at its end, and no prompt`() =
        runTest {
            val llm = scripted(decision("click", "\"ref\": 3"), decision("click", "\"ref\": 3"), DONE_ANSWER)

            loop(llm, screenshots = ScreenshotPolicy.STEP_END, level = EvidenceLevel.FAILURES)
                .execute(runtime, "Daxil ol", AgentTestData.step())
                .status shouldBe ActionStatus.SUCCEEDED

            val last = evidence.stepList.last().stepId
            artifactsOf(ArtifactType.SCREENSHOT).map { it.stepId } shouldContainExactly listOf(last)
            artifactsOf(ArtifactType.A11Y).map { it.stepId } shouldContainExactly listOf(last)
            artifactsOf(ArtifactType.PROMPT).shouldBeEmpty()
        }

    @Test
    fun `a step that failed keeps the prompts of its last decisions, so what the agent saw can be read`() =
        runTest {
            val llm =
                scripted(
                    decision("click", "\"ref\": 3"),
                    decision("click", "\"ref\": 3"),
                    decision("click", "\"ref\": 3"),
                    decision("report_problem", "\"kind\": \"bug\", \"note\": \"Ödə düyməsi yoxdur\""),
                )

            loop(llm, screenshots = ScreenshotPolicy.STEP_END, level = EvidenceLevel.FAILURES)
                .execute(runtime, "Ödə", AgentTestData.step())

            val prompts = artifactsOf(ArtifactType.PROMPT)
            prompts.map { it.stepId } shouldContainExactly evidence.stepList.takeLast(3).map { it.stepId }
            val text = artifacts.contents.getValue(prompts.last().artifactId).decodeToString()
            text shouldContain "Elements:"
            text shouldContain "Ödə"
        }

    @Test
    fun `at the full level every decision keeps its screenshot, page tree and prompt`() =
        runTest {
            val llm = scripted(decision("click", "\"ref\": 3"), decision("click", "\"ref\": 3"), DONE_ANSWER)

            loop(llm, level = EvidenceLevel.FULL).execute(runtime, "Daxil ol", AgentTestData.step())

            val steps = evidence.stepList.map { it.stepId }
            artifactsOf(ArtifactType.SCREENSHOT).map { it.stepId } shouldContainExactly steps
            artifactsOf(ArtifactType.A11Y).map { it.stepId } shouldContainExactly steps
            artifactsOf(ArtifactType.PROMPT).map { it.stepId } shouldContainExactly steps
        }

    @Test
    fun `at the minimal level a passing step keeps only its last screenshot`() =
        runTest {
            val llm = scripted(decision("click", "\"ref\": 3"), DONE_ANSWER)

            loop(
                llm,
                screenshots = ScreenshotPolicy.STEP_END,
                level = EvidenceLevel.MINIMAL,
            ).execute(runtime, "Daxil ol", AgentTestData.step())

            artifactsOf(ArtifactType.SCREENSHOT).map { it.stepId } shouldContainExactly listOf(evidence.stepList.last().stepId)
            artifactsOf(ArtifactType.A11Y).shouldBeEmpty()
        }

    @Test
    fun `on a nearly full disk even the full level keeps only the minimum`() =
        runTest {
            val llm = scripted(decision("click", "\"ref\": 3"), decision("click", "\"ref\": 3"), DONE_ANSWER)

            loop(llm, screenshots = ScreenshotPolicy.EVERY_ACTION, level = EvidenceLevel.FULL, nearlyFull = { true })
                .execute(runtime, "Daxil ol", AgentTestData.step())

            artifactsOf(ArtifactType.SCREENSHOT).map { it.stepId } shouldContainExactly listOf(evidence.stepList.last().stepId)
            artifactsOf(ArtifactType.A11Y).shouldBeEmpty()
            artifactsOf(ArtifactType.PROMPT).shouldBeEmpty()
        }

    private companion object {
        /** How long a page that sends nothing after a click is looked at before the next decision. */
        val QUIET_MS = (DefaultAgentLoop.ANSWER_POLL * (DefaultAgentLoop.ANSWER_CHECKS - 1)).inWholeMilliseconds

        const val DONE_ANSWER = """{"reason": "finished", "tool": "done", "summary": "Done"}"""
    }
}
