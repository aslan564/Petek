# Pətək architecture

Pətək is one JVM process. An orchestrator runs N tester agents as coroutines. Each agent owns one isolated browser
context on one of the shared Chromium browsers and writes evidence to one SQLite database. The code is split by
**feature**. Every feature follows **clean architecture** (domain → application → infrastructure), and all wiring
happens in `app/` (the composition root).

There is no fixed number of testers: a campaign may ask for 30, 100 or 500, and nothing refuses it. How many a machine
handles depends on its memory and cores, so `petek capacity` *recommends* a maximum (and `run` warns when a campaign
asks for more) but never enforces it. Agent ids grow without a bound (`a01`..`a99`, `a100`, `a1000`, ...) and are
ordered by number everywhere.

## Modules

| Module | Responsibility | Key ports (domain) | Infrastructure |
|---|---|---|---|
| `core/domain` | Shared kernel: ids (agent ids of any length, ordered by number), harness clock, `Secret`, `TargetPolicy`, `Role`, `RegistrationMode`, `PathSegments` (which address segment names one object, shared by the explorer's page patterns and the testers' checks) | `IdGenerator`, `HarnessClock` | UUIDv7 ids, system clock |
| `core/sqlite` | One SQLite database per evidence dir (WAL, busy timeout, single writer; writes and start-up schema statements open with `BEGIN IMMEDIATE`, so a read-then-write never fails on a stale snapshot) | — | Exposed 1.x JDBC |
| `features/campaign` | Campaign/scenario model, actor grammar, templates, validation, the target profile with its flows (contract flows by default), overlays, API prefix and pacing | `CampaignSource`, `ActorExpressionParser`, `TemplateRenderer`, `CampaignValidator` | kaml YAML reader with line numbers |
| `features/identity` | Deterministic identity registry for any number of testers (unique names via patronymics and ordinals, e-mail, password, phone, role, department, registration mode) | `IdentityRegistryGenerator`, `PasswordDeriver`, `IdentityRepository` | SQLite repository |
| `features/evidence` | Runs, steps, events, receipts, artifacts, assertions, findings, usage | `EvidenceRecorder`, `EvidenceQuery`, `RunRepository`, `ArtifactStore` | SQLite + file system |
| `features/ownership` | Proof that the site under test is the owner's (ADR-0012): the code to publish, the file and DNS probes, loopback/private exemption, a 30-day ledger; sites open for testing by anyone | `SiteOwnership`, `OwnershipProbe`, `OpenTestingProbe`, `HostLocality`, `OwnershipLedger` | HTTP file probe, JNDI DNS probe, SQLite ledger, the site's open-testing file, Pətək's list of such sites |
| `features/mail` | Verification codes and invitation links (also by a site's own link pattern) from the test inbox | `Mailbox`, `VerificationExtractor`, `AwaitVerificationUseCase` | Mailpit REST client, the target's test API (`GET /test/emails`) (Ktor) |
| `features/oracle` | Target test API (source of truth "C") | `TargetOracle`, `JsonFieldSelector` | Ktor client with `X-Test-Token`, `is_test` guard |
| `features/browser` | Isolated browser sessions, snapshots for the LLM, real-time transport detection, accepted-and-recorded JavaScript dialogs, localStorage seeded before page scripts, the mutating requests each page sends to the target (race evidence), the credential headers the page itself sends the target (`PageCredentials`: its token for `http_status` probes, masked everywhere), a click the server answers with a file (a `download` link or any attachment) saved and told to the agent as `downloaded <name> (<size>, <type>)` | `BrowserEngine`, `BrowserSessionFactory`, `BrowserSession` | Playwright (browser servers sharded by load, thread-confined sessions) |
| `features/llm` | Structured-output LLM calls, retries, concurrency limit, usage metering; open provider keys (`LlmProviderKey`) | `LlmClient` | Command-line AI agents through one `CliAgentLlmClient` with a profile each (any tool the owner describes in `.env`, `codex exec`, `gemini -p`, `opencode run`), the Anthropic Java SDK, and one Ktor `OpenAiCompatibleLlmClient` (OpenAI, Ollama, Groq, Mistral, OpenRouter, LM Studio; strict `json_schema` → `json_object` → schema in the prompt) |
| `features/agent` | Tool whitelist, decision protocol, agent loop, deterministic `run` functions that execute the target's flows | `DecisionProtocol`, `LoopDetector`, `AgentLoop`, `RunFunction`, `TesterAgent` | — |
| `features/verification` | Typed assertions (visible_text, not_visible, oracle, http_status, count, saved_once, download, latency_max, only_one_succeeds, sql, db), `known_issue` notes (`KnownIssueRule`), race evidence from each actor's own requests | `AssertionEvaluator`, `VerifyStepUseCase`, `RaceEvidence`, `SqlProbe`, `DbProbe` (`JdbcDatabases`: `PETEK_SQL_URL[_<NAME>]`) | JDBC for `sql` and `db` (SQLite, PostgreSQL) |
| `features/orchestration` | Run lifecycle, actor resolution, event bus, scheduler with pacing, watchdog, teardown, repeat, live board, the orchestrator's task plan for live views | `EventBus`, `ActorResolver`, `MonitorView`, `CampaignRunner`, `RunFinalizer` | in-process bus, Mordant board |
| `features/reporting` | Three-source judge, stability analysis, Markdown + HTML report | `Judge`, `ReportWriter` | kotlinx.html |
| `features/capacity` | Recommends (never enforces) the maximum number of testers for this machine | `HostResourceProbe`, `SessionCostProbe`, `CapacityAdvisor` | `/proc` + cgroup v2 memory, measured browser sessions |
| `features/scenarios` | Versioned scenarios reviewed by the owner (draft, approve, freeze), YAML diff, triage of a run's surprises into system bug / model gap / scenario bug with v2 proposals (Faza 7) | `ScenarioRepository`, `TriageRepository`, `ScenarioValidator`, `ScenarioFiles`, `TextRedactor` | SQLite repositories (immutability enforced by triggers), campaign-loader validator, file system |
| `features/dashboard` | Local web panel: live agent board, instructions ("Test et"), explorer, scenarios, orchestrator task matrix, reports; the MCP face of the same use cases (`infrastructure/mcp`: stdio JSON-RPC server, 30 tools, write gating) | `PanelBackend` (`PanelCapacity`, `PanelExplorer`, `PanelScenarios`, `PanelRuns`, `PanelReadiness`, `PanelTestFlow`, `PanelSites`, ...); `LiveDashboard` is a `MonitorView` | Ktor CIO server + SSE, one self-contained page (vanilla JS); MCP over stdio |
| `features/explorer` | Explorer agent (PLAN.md Faza 6–7): learns a site model, records findings, generates campaign drafts, diffs model versions | `ExplorationRepository`, `ExplorationObserver`, `TestTargetCheck` | SQLite repository |
| `app` | CLI (`init`, `test`, `plan`, `run`, `report`, `compare`, `teardown`, `smoke`, `doctor`, `capacity`, `probe`, `panel`, `mcp`, `verify`, `findings`, `dev`; `--json` on doctor/init/verify/test/plan/run/report/compare/findings/teardown/capacity/probe/smoke), `.env` config, composition root, logging, the web panel's backend (`PanelCore` = the object graph, `WebPanel` = served over HTTP, `McpCommand` = served over MCP); `init` (`app/init`) writes a project's `.env`, `.petek/` profile, skill pack and testing guide, per-agent instruction fragments and MCP entries; the platform bundles (`bundle` task: jlink runtime + one Playwright driver) | — | Clikt, logback |
| `launcher/` | The `@aslanovaslan/petek` npm package: `npx @aslanovaslan/petek` downloads the release bundle for the machine once (SHA-256 checked) and runs it; no dependencies, tested with `node --test` against a local stand-in release | — | Node 18+ |
| `docker/` | The image `ghcr.io/aslan564/petek`: the Linux bundle on Playwright's official image (Chromium inside), one build for amd64 and arm64; `prepare-context.sh` lays a bundle out for it | — | Docker buildx |
| `testing/fake-target` | A small portal-like site + Mailpit-compatible API + test API, implementing `docs/TARGET_CONTRACT.md` | — | Ktor server + SSE |
| `e2e` | Architecture rules (Konsist) and end-to-end runs against the fake target with real Chromium | — | — |

## Dependency rules

```mermaid
flowchart TD
  app --> dashboard & explorer & orchestration & reporting & capacity & scenarios & llm & mail & oracle & browser & identity & evidence & campaign & sqlite[core/sqlite]
  dashboard --> orchestration & identity & evidence
  orchestration --> agent & verification & identity & evidence & campaign
  scenarios --> campaign & evidence & llm
  agent --> browser & llm & mail & oracle & evidence & identity & campaign
  verification --> browser & oracle & evidence & campaign
  reporting --> evidence
  capacity --> browser
  explorer --> browser & llm & campaign & evidence & sqlite
  identity & evidence & scenarios --> sqlite
  campaign & identity & evidence & mail & oracle & browser & llm & capacity & scenarios --> core[core/domain]
```

Inside a feature, `domain` imports nothing from `application` or `infrastructure`, and nothing from frameworks.
`application` never imports any `infrastructure`. Only `app` may import another feature's `infrastructure`.
`e2e/src/test/kotlin/.../ArchitectureTest.kt` enforces these rules with Konsist.

`petek.kotlin-jvm.gradle.kts` gives every test a time limit (5 minutes; 15 for end-to-end, 60 for scale and live runs), in a thread of
its own: one that hangs fails with the stacks of all threads.

## Run lifecycle (`petek run`)

```mermaid
sequenceDiagram
  participant CLI as app (CLI)
  participant R as CampaignRunner
  participant I as Identity
  participant B as BrowserEngine
  participant A as Agents (xN)
  participant V as Verify
  participant F as RunFinalizer
  CLI->>R: run(campaign)
  R->>I: plan identities (seed, run tag)
  R->>B: start the first shared Chromium (more on demand)
  loop setup, then steps
    R->>A: resolve actors, wait_for, perform do/run (parallel)
    A-->>R: ActionOutcome (+ evidence)
    R->>R: emits → EventBus (t0)
    R->>V: assertions per actor / group
  end
  R->>R: teardown (finally, is_test only)
  R->>F: judge findings + write report
```

1. **Plan.** Load and validate the campaign. Derive the run tag from the run id and build the identity registry.
   Persist the run record and the identities.
2. **Browser.** Start the first Chromium browser server. Every session gets the profile's `local_storage` seeded into
   the target origin before any page script runs. Each agent opens its own context with its own Playwright
   instance on its own single thread. A server hosts at most `contextsPerBrowser` sessions (`PETEK_CONTEXTS_PER_BROWSER`,
   default 20); when every running server is full the next one starts, and each new session goes to the least-loaded
   server with room. 100 agents therefore use five browsers, 500 use 25. Sessions open a bounded number at a time
   (one per core, 4..16), so a large run starts without overloading the machine. JavaScript dialogs (`alert`,
   `confirm`, `prompt`, `beforeunload`) are accepted as they open and recorded; the agent loop and the run functions
   add them to the step detail and to what the model sees next.
3. **Steps.** For each step:
   - Resolve its actors.
   - A step with `emits` first has the receivers of its event start watching their own pages for the text of their
     `visible_text` (Faza 24.10), so the moment the text appears is timed by the page, whatever the agents do until
     the receivers' step runs; a text already there is `stale_text`, not a delivery (`{pass}` in the text makes every
     wave's and the swap's publication new).
   - With `wait_for`, each actor waits on the event bus. The receipt is recorded when the event text shows up on
     screen (`visible_text`), with the latency from the write behind the event (t0) to that moment (t1).
   - Each actor performs its `do` (LLM loop) or `run` (code). All actors of a step run concurrently. `parallel: true`
     additionally starts them at the same instant (a barrier), which race tests need. Otherwise `campaign.pacing`
     starts their actions `start_stagger_ms` apart in agent id order (measured from the step's start, so waiting for an
     event is not paced) and at most `max_parallel_actors` at once, against the per-IP limits of a real site; within a
     `do`, `action_gap_ms` keeps one tester's requests apart (per-user limits) and a `429` of the site or its declared
     API is waited out (5 s doubling to 60 s) before the next decision. A step
     that only asserts (no `do` or `run`) sends nothing to the site and is not paced. A `parallel` step ignores the
     limit, so `petek plan`, `petek run` and the panel warn (never block) when one can start more actors than
     `max_parallel_actors` (`CampaignValidator.warnings`, Faza 24.15).
   - With `emits`, and when the action could be judged, the object id is read from the configured id source and the event is published with t0: the
     answer to the actor's own write request (`emits.request`, else its first accepted one), the publish time kept
     apart; without a write the page showed, the publish, and latencies become a range.
   - Assertions are evaluated per actor. `only_one_succeeds` is evaluated per group, from evidence (see "Races").
   - In a step whose assertions test a refusal with `http_status` 401/403, the runner reads the actor's own requests
     after the action: a matching write the site accepted (status < 400) fails the step with `forbidden_accepted`, a
     defect of the site whatever the agent said, with a screenshot of the page (`StepExecutor.refusalBreached`,
     Faza 24.2). The scenario's path is rendered with encoded values, like the probe's, and both paths are compared in
     one canonical form (`TargetPath.canonical`), so a value with a space, `+` or `ə` still matches.
   - `on_fail: abort` stops the run; `continue` goes on.
   - A `login` or `register_and_login` of the setup that was lost at the sign-in (`login_failed`, `browser_error`, `timeout`) gets
     one more try (`SignInAgain`): 5 s after the step's other actors are through, one tester after another, as a `login` under the
     same correlation id. A sign-up is never repeated. The first try and its assertions are recorded `SKIPPED`; the assertions
     are evaluated after the second try. Once three second tries failed in the same way and none got in, the other testers keep
     their first result, recorded then as the failure it is.
   - A step with `screen` runs in a window of that size: `StepExecutor` sets it before the step and puts the usual one back
     after it, and `RestoringBrowserSession` keeps it when a page is restored.
   - With `--swap-accounts` (Faza 18) the testers who finished the main steps pass their accounts on in a ring: each
     account opens in a fresh browser with its saved session, on the target's home page (`swap_open` evidence, where
     it landed), and a fresh agent runs the main steps again as `<step>@swap`. A `wait_for` takes only an event
     published after the start of its emitting step's latest execution (`RunState.eventCursor`), so the swap never
     hands a receiver the first pass's event (Faza 24.4). A tester that failed a main step stays out
     (`swap_accounts` SKIPPED), and so does the whole swap in a run with waves.
4. **Watchdog.** An agent with no progress for `inactivityTimeout` is marked `blocked`. Its current action is cancelled
   and it moves to the next step. Waiting for one of the shared AI slots (`PETEK_LLM_CONCURRENCY`) and waiting for the
   provider's answer never count as inactivity (`LlmCallObserver`, 2026-10-01), so a big run's queue never blocks a
   tester; an AI attempt still unanswered after its own bound is `blocked` with `llm_unavailable` (the surroundings),
   inactivity alone stays `timeout`. Checks after an action that did not complete are recorded SKIPPED ("not
   evaluated"), never as a site defect; so are those after a written flow that stopped at a `browser_error`.
5. **Roll call.** At the start the run records its `roster` (every planned tester) and, from the host probe, its
   `capacity` record (`within_capacity` or `over_capacity`, never a verdict). When the run concludes (passed, failed,
   aborted or cancelled), every planned tester × step without a result of its own gets a `not_reached` record saying
   why (`run_aborted`, `wave_not_started`, `failed_earlier`, `never_reached`); a tester left out of a step that began
   without it (out since its gate or browser failed) keeps the runner's `skip` record, which the report reads the same
   way. A step no tester ran in any pass gets an `uncovered` record (FAILED, `not_covered`, so the run cannot pass),
   unless a pass the run stopped before (a wave that never began) would have given it to someone: that pass's
   `not_reached` records name those testers instead. An early stop gets an `abort` record (steps not run and steps cut short,
   per wave), and
   the closed roll call a `roll_call` record. A crashed
   browser context is restored with the storage state saved since. So is one that gave no answer: a browser call that runs
   `EngineSettings.hungAfter` (150 s) longer than it waits by itself has its session's own driver process ended
   (`ConfinedThread.breakOff`), and a call left behind by a cancelled step holds up closing the session for 10 s at most.
   When an agent says that it sent, saved or created something and its browser saw no writing request, the harness adds that
   to the step's summary (`NothingSent`); the outcome stays what it was. The report's "Testerlərin yoxlaması" sets the
   planned testers against who acted and lists who did not get to which step and why; it says nobody is missing only
   when the roll call was closed, so a process killed before its end leaves a report that says the roll call is
   missing, never that everyone finished.
6. **Teardown.** In `finally`, the test company recorded as a run resource is deleted. The oracle refuses companies
   that are not `is_test`.
7. **Finalize.** The judge turns assertion records into findings. The report (Markdown + HTML) is written to
   `evidence/<run_id>/report/`; its PDF (`report.pdf`) is printed only when asked for (`ExportReportPdfUseCase` over the
   `ReportPdfPrinter` port; the app gives `PlaywrightPdfPrinter`, Chromium's own print of `share.html`). Its summary also names what the scenario left unchecked: the campaign's `coverage:`
   lines, recorded as a `SYSTEM` step (`coverage`) when the run starts, and every `run` step that could
   not judge: a check says so with `couldNotJudge(what, why)` (`RunEngine.kt`), which sets `ActionOutcome.judged = false`, kept as
   `StepRecord.judged`. Such a step is `SKIPPED`, neither passed nor failed. A form whose button or field something lies over
   ends so too (`ControlCoveredException`), not as a `browser_error` of the site. The words `NOT_JUDGED` ("could not judge") alone
   decide nothing, except for rows written before that column existed. A check led to a page closed to testers ends so, too;
   signing in or up there fails (`RunFunctions.ACCOUNTS`). For a run started
   by `petek test` or the panel's one-button test the app also writes what the explorer noticed as a `SYSTEM` step
   (`explorer_notes`, `ExplorerNotes`); the report shows it as a section of its own and counts it nowhere.

The live console board fits the terminal whatever the number of agents: a headline counts the agents per state, the
rows show the agents that need attention first (working, blocked, failed, waiting) and one line counts the rest.

## Races (`only_one_succeeds`)

A race step (`parallel: true`) asks that exactly one actor wins, e.g. two managers approving the same ticket. Who won
is decided by code from each actor's own requests (AGENTS.md rule 2), never by what its agent says:

1. **Browser.** Every session records the mutating requests (`POST`, `PUT`, `PATCH`, `DELETE`) its page sends to the
   target's origin, or to its API's when `api_prefix` is a full address (`SessionOptions.observedApi`), form posts and
   `fetch`/XHR alike, with the URL path (no query), the answer's status and the harness time it saw the answer
   (`BrowserSession.mutations(since)`). An answer the browser hid from the page for its missing CORS headers is read from
   the browser's own network log (`HiddenAnswers`). Requests made by `BrowserSession.request` (assertion probes) and
   requests to other origins are not included; the run only names those origins when no API is declared
   (`other_origins`).
2. **Orchestration.** Right before the action the runner reads the actor's requests once (so answers to earlier
   requests are timestamped first) and takes the start time; after the action it reads the requests since then.
   `only_one_succeeds: {request: "<METHOD> <path regex>"}` names the request that decides; it is required, since with
   every mutating request an unrelated accepted one (a notification marked read) would make a second winner. An actor
   won when one matching request was accepted (status < 400) and none was refused (403, 409, 422); a refusal of the
   same request it had already won (a double submit) does not count. Only a winner emits the step's event.
3. **Lost race.** An actor that was refused as already decided (409/422), or that gave its answer (success claimed,
   a problem or a refusal reported) without sending a matching request while another actor won, did what a race
   expects: its action is recorded PASSED with detail `lost_race: <decisive request>; won by <agent>; agent: <summary>`
   and it is no failed agent. Reporting treats it like the expected `permission_denied` refusal, including the agent's
   own records of that action (same correlation id); the report shows "yarışı uduzdu". Any other answer to the
   actor's own request (403, 400, 404, 5xx) is never a lost race: when its agent claimed success anyway, the action is
   FAILED with `request_failed: <request>; agent: <summary>` (an INVESTIGATE finding), otherwise the agent's own
   failure stands. A race interrupted by the budget or an abort still records the racers that already acted.
4. **Verdict.** `verification` passes when at least two actors raced (reached the start line and acted), at least
   two of them sent the deciding request, exactly one actor won and the requests of every actor could be read. It fails
   when the site decided wrongly: two winners (`several_winners: ...`, a SITE_CHECK finding about the site: the site's
   own answers show it, the owner's decision of 2026-09-30), or every attempt refused (an INVESTIGATE finding, since a
   scenario can cause it too). It is `INCONCLUSIVE` (Faza 24.12: no finding about the site, the "tool gap" shelf, and
   the run is not PASSED; `petek run` exits with 3 when nothing else failed) when the evidence cannot decide: one racer
   is no race (a race step whose other actors are in another wave, failed earlier or stopped before the start line:
   `a race needs at least 2 racing actors; only a02 raced`, whoever won); no racer sent the request (`no_attempt: no
   racer sent a request matching ...`); only the winner sent it while the others found the object decided and did not
   ask (`uncontested: ...`, the owner's decision of 2026-09-30: the site was never asked two decisions at once); or
   the requests of an actor could not be read while no second winner is proven. The observed text lists the decisive request per actor (`a02 POST /tickets/t2/approve
   -> 303; a03 POST /tickets/t2/approve -> 409`; an actor that never acted shows `did not race`). With `oracle: {path,
   field, equals}` and a test API, the target's final state must match too, and its answer is kept as an ORACLE
   artifact.

## Live task plan

Besides the agent board, `MonitorView` receives the orchestrator's plan and progress, for the web panel (the console
views may ignore them; the methods have no-op defaults):

- `planReady(RunPlan)`: every step (phase, actors as written, `do`/`run` text, `emits`, `wait_for`, `parallel`,
  assertion types) with the agents that act in it. Sent once the agents' sessions are open and again before a step
  when an agent that failed meanwhile changes who runs the remaining steps; steps already run keep their agents.
- `taskUpdated(TaskUpdate)`: every step × agent transition, `PENDING` -> (`WAITING_EVENT`) -> `RUNNING` ->
  `PASSED` | `FAILED` | `BLOCKED` | `LOST_RACE`, or `SKIPPED` (agent failed earlier, run aborted, never reached).
- `eventPublished(PublishedEvent)` and `eventReceived(event, agent, latencyMs, received)` for the event timeline.

## What a tester sees of a page

`page-indexer.js` numbers the visible interactive elements (up to 3000; an open dialog's are always kept) and marks
those in a dialog and those in the browser window. Interactive is what the page marks as such (links, buttons, fields, ARIA
roles, `onclick`) and, as `clickable`, the outermost element with a hand cursor: a row or card whose click only a script
handles. Those come after real controls whenever not everything fits. `PageSnapshot.render` lists at most 150 of them: the ones
`find_element` looked for have the first right to a place, then the open dialog's (shown first, under its own heading with its text), those in the window, the end of the
page and its start, with every gap counted and named by the headings it is under (`… 9 elements omitted here (under
"Leave")`, from the last `h1`–`h6`, `legend` or `role=heading` before each element); text longer than
4000 characters is shown in parts that overlap by 100, says how much is shown and names `read_page`, which moves the next
turn to the next part (after the last, the first; any action on the page starts at the first part again). An element's name follows W3C accname as Chromium computes it (`aria-labelledby`, `aria-label`, its label, its
own text, then `title` and `placeholder`); a `title` or `aria-describedby` that is not the name is shown as
`(description: "…")` and found by `find_element`. The loop detector compares the whole page, so a change the list leaves out
is progress too. `PETEK_EVIDENCE` (`EvidenceLevel`: `minimal`, `failures` default, `standard`, `full`) decides what a
`do` step keeps: which turns leave a screenshot (`ScreenshotPolicy`; an older env file's `PETEK_SCREENSHOTS` still
decides alone) and an accessibility tree, and which decisions keep their prompt (`NNNN-prompt.txt`). The last turn and
those that did not pass always leave a screenshot. Below `full` the prompts of the last 3 decisions wait in memory and
are written only when the step fails, so a failure can be read without running the test again (the testers' P7).

The prompt's text is for the model and for a person reading a failure, not for other programs: it may change in any
release. Every user turn names its version (`Page format: 5`, `PageSnapshot.FORMAT`), raised whenever the page text
changes visibly (0.6.0 put an open dialog first, unannounced; the testers' P6; 3 brought accname names, descriptions
and named gaps; 4 the true length of a cut text, `read_page` and script-made clickable rows; 5 what is inside frames and how many elements were left out), and CHANGELOG.md says what changed.
A program that needs a stable view of the run reads the MCP tools (`petek mcp`) or the evidence database.

## When the site's guard or the tester's own network is in the way

`BotCheck.kt` (features/browser/domain) recognises the page a site's guard puts before the site: a short page with few elements,
nothing to type into, and a phrase such checks use or the title "Just a moment...". It is given 20 s to pass by itself
(`staysOnBotCheck`) and never answered. One that stays is `bot_check`, a problem of the surroundings. `RunTrace.openUrl` waits it
out for run functions, `DefaultAgentLoop` for the model, which never sees the check, and the explorer in `PageCapture.load`.
`StepExecutor` overrides whatever was concluded from such a page: the assertions that read the page are not evaluated.

`OwnNetwork` names the errors of the tester's own connection (`ERR_NETWORK_CHANGED`, `ERR_INTERNET_DISCONNECTED`,
`ERR_NETWORK_IO_SUSPENDED`). `HealthRecorder` drops them, with the page's own "Failed to fetch" beside them, and a page that failed to
open for that reason is opened once more. A refusal of the tester's own proxy (`OwnNetwork.keptAway`, the one list of these errors)
is no fault of the site either: `FailedRequests` leaves it out and `PageHealth.keptAway` keeps the addresses. Behind a proxy a name
nobody knows is refused in the same words, so such a picture is advice there, too.

`FailureKeyGroups` (evidence/domain) holds the keys several features sort by: `SITE_CHECKS`, the site's own defects, and
`SURROUNDINGS` (mail, AI, rate limit, bot check) with their words. Reporting, scenarios and the agent take them from there;
`KeysStayTogetherTest` (app) fails when a `FailureReason` is missing from `FailureKeys`, or a run function is in none of its groups.

## When the site itself fails under a tester

`PageHealth.lastPage` (`PageAnswer`) is the site's answer to the tab's last own page load: method, address, status and
whether an address was opened or the page led there; redirects are skipped. When a `do` or flow step fails while that
answer is a `5xx`, or a `4xx` on an empty page the tester did not open by address, `StepExecutor.siteAnswers` changes its
reason to `error_page`, a site defect. Reasons that are not about the page (AI, budget, rate limit) and steps that expect
a refusal keep theirs. `FailedRequests` adds the failed requests of the step to its reason, and a passed step with a `5xx`,
or one that ended on a page the site refused (`4xx`, unless the step expects a refusal), leaves a `page_errors` record. The agent loop tells the model the same after each action and records a page without text
and elements as `blank_page`.

A snapshot numbers the page's own elements first and then those of its visible frames (`FrameReader`: at most 10, nested ones too,
none smaller than 20 px a side), by the same script run inside each. They stay apart in `PageSnapshot.frames`, because a frame is often another site's:
the explorer and the checks of the page itself read `elements` and `visibleText`, the agent works with `reachable`. A text is waited for in the
page, and once a second in its frames, so no latency is taken from one (`WaitOutcome.inFrame`). A frame that has shown no document yet
is never asked anything, because Playwright would wait for it without a limit. The agent loop refuses to act inside a frame whose
host is not one of the site's (`FrameView.address`), and `ClosedPathsBrowserSession` empties one whose page is closed to testers.

Every session that stands around another one (`RestoringBrowserSession`, `ClosedPathsBrowserSession`, `ProgressReportingSession`,
`ReadOnlyBrowserSession`) is tested with `EveryCall` (test fixtures of `features/browser`): a method added to `BrowserSession` fails
these tests until somebody has said what each of them does with it.

`BrowserSession.downloads(since, patience)` lists the files the session's pages gave (`DownloadRecorder`: noted when Playwright reports
them, from the first page and every tab, measured through a temporary copy when asked for; Playwright's wait for a file has no limit, so `Alarm` cancels one that takes too
long, or it would hold the session's thread and with it the end of the run). The `download` assertion
(`DownloadCheck`) waits for one that began after the step's action.

The `in_view` assertion asks `BrowserSession.windowPlace` (`window-place.js`): the element or text is visible, wholly inside the window
and not covered at its middle, nor at two of the four spots around it. It looks again until `within_s` (5 s by default) is up.
A text that only a frame of the page shows is `INCONCLUSIVE`: the page cannot tell where it stands in the window.

`petek report <run> --with <folder>[@<run_id>]` reads other evidence stores through a temporary copy of their database
(`EvidenceFolder`; a folder without one is refused, never created), and `JoinReportsUseCase` sets the finished runs side by side: the gravest result, each
finding once with the runs that saw it, each scenario step's outcome per run. It writes `<evidence>/joined/<run>/`, with links to the runs'
own reports where they exist. There is no joined `junit.xml`; CI systems take one file per run.

`resolve-option.js` picks a list's option by label or value, letter case and accents aside, by the name before a bracket,
or without the label's first letter; it never takes an option that only contains the words. `BrowserSession.select`
returns the label it chose.

## How fast the pages a tester opens are

`page-watch.js` runs in every page before its own scripts and only listens: to paints and layout shifts, and, through the
Navigation API, to a change of the page's path that loads nothing. `BrowserSession.takeOpenedPages()` hands over what
opened since it was last asked (`opened-pages.js`): `OpenedPage.Loaded` with the browser's own numbers, or
`OpenedPage.ScreenChanged` with the time until the screen's last change that no pause of 500 ms separates from the change
of path (waiting for a server is no pause), an estimate by nature. The session reads the page once more just before an
action leaves it, so a page is not lost to the next one, and gives an answer that is still ending 100 ms; pages answered with 400 or more are dropped. `StepEvidence` asks after each step's
record is written, for at most 2 s, so the step's result never depends on it, and stores the pages of the
site under test in `page_timing` by path (`/orders/{id}`, no query; `screen_ms` only for a change of screen).
`site_health` discards what its checks opened (a reload, other screens, no cookies) and times pages itself (`perf`).

## Target flows

A site's sign-up, login and invitation are data, not code, so Pətək fits any site (a real site usually differs from
docs/TARGET_CONTRACT.md in almost every flow; `docs/examples/company-portal.yaml` is such a site). `target_profile.flows` in the campaign holds flows
by name; the `run` functions execute them through the agent's `FlowRunner`:

| Run function | Flows |
|---|---|
| `register_owner` | `register_owner`, then (test API) the company id and code published for everyone; `login` when the page shows nobody signed in; `verify_identity` unless a flow asserted the identity; the storage state saved unless a flow saved it |
| `register_and_login` | `join_by_invite` or `join_by_code` by the identity's registration mode, then as above; up to 3 attempts, and once the flow passed `account_created` a retry signs in with `login` instead of registering again. On a site without companies the tester's gate decides: `self` follows `sign_up` (name, e-mail, password), `login` signs in with the owner's account it was given, `guest` only opens the home page |
| `login` / `verify_identity` | `login` / `verify_identity`. `login` with `expect: refused` (and an optional `message`) passes only when the page shows its sign-in error (the flow's `fail.error`) and no request of it was answered with a 5xx (a 5xx of an address the profile does not name as the API leaves it undecided: `missing_prerequisite`); a sign-in that goes through is `access_not_refused`, a 5xx is `unhealthy_page` (the site's defect, not the tester's), and either way the tester is not marked active |
| `site_health` | no flow: blind checks decided by code from what the browser saw (links, console/network errors, slow requests, back button, the width of a phone and of a narrow one (320 px), buttons covered, controls and texts lying over each other, texts cut off without a sign or with three letters or fewer left before it (not the words of a menu folded to nothing or waiting beside the screen), and menus and dialogs that open outside the screen on a phone or tablet (`open-layers.js`, with nothing let out that writes) (a page without a viewport tag is told once for the tag instead of what only its narrow window shows, `PageFacts.sizedForPhones`; its menus are still measured in the narrow window), session expiry, then `login` again) over `pages`; a page that leads a signed-out tester to the sign-in page is not judged as itself; and `perf`, which never fails a step: each page's own timing as the browser measured it (first byte, DOM ready, load, largest contentful paint, layout shift) is recorded per page and screen (`page_timing` table) for the report's "Səhifə sürəti" and `petek compare`; `look`, only when named and never failing a step either, takes each page's look on its screen by code (settled, at the top, CSS scale down to `look_max_height`, a second load; masks measured, never painted: `target_profile.visual.mask`, `look_mask`, `data-petek-mask`, embeds, date/time texts, the run's own texts) as `VISUAL` frames and a `page_look` row (`BrowserSession.look`, `look-settle.js`, `look-read.js`) for `petek compare`'s "Görünüş" (`CompareLooks`: the `RasterCodec` port, `ImageIoRasterCodec` in reporting infrastructure, pictures and `visual.json` under `report/visual/<baseline>/`; ADR-0014); `share: pages` deals the pages out among the step's testers, `share: links` has each tester check every page but ask about only its share of the links |
| `page_checks` | no flow: what a visitor sees on each page, checked by code (in-page anchors, broken images (one of another host that the tester's own proxy let nobody through to is advice, `PageHealth.keptAway`; a link to such a site is still told as unanswered), alt texts, title, one `h1`, description and language, duplicate titles, links to other sites asked once, language versions: each `hreflang` version answers, says its language and names the page back, lists: a list the explorer saw the visitor shown still shows an object, on the desktop, totals: a total that is not the sum of the lines above it, for each order on the page, judged only when every amount on the page belongs to such a sum, plural: a counter of one thing in the plural ("1 items", English pages), repeats: a sentence written twice, one right under the other, leaks: `undefined`, `NaN`, `[object X]` or `{{name}}` shown where a value belongs, or `&amp;` for `&`, not judged on a page that speaks of programming, counts: a number of objects the page tells that is not the number its list shows, order: "newest first" over a list that starts with the oldest, objects: an entry whose link opens another entry's page, or whose only price or date is another one there, next: a next page with the same entries; these four on the desktop, and only when the whole list is shown, `ShownList`; `access`: fields without a label and buttons without a name a screen reader could say, things only a mouse can reach, a Tab that jumps back, a star nobody hears of, texts too faint to read (`access-facts.js`, `AccessWords`); `formats`: a number with a tail of digits, a date as programs write it, one price written in two ways (`ValueFormats`); `totals` also reads a summary by its names, subtotal, discount, tax, delivery and total (`OrderSums`)) over `pages`; `share` as for `site_health` |
| `direct_url` | no flow: opens someone else's object by its `path`; passes when the site refuses (401/403/404, another page, or the object's `text` not shown). It says it could not judge when a bot check answers, when the home page, a page it names or one above the object's address links to the object for this tester (at most 8 pages are looked at), or when the list there shows only a part. Drafts write it only for objects the visitor never saw, or for a draft (`Drafts`, Faza 19) |
| `empty_form` | no flow: sends the form of the button `submit` on `page` with its text fields empty, then filled in, and compares by code what the site did: the same accepted requests, the same address afterwards and the same texts but for what was typed is `empty_form_accepted` (the site's defect); after a refusal up to three needed fields (`required`, a star, a name or title) are left empty one at a time. A refusal, silence or another text passes; a form that is not accepted filled in either is not judged, and the summary says so; one turned down for a text that is too short is filled in once more with one as long as the site says (`LeastLength`). `FormValues` writes what the words on a field ask for, else the form of what its example shows (`FieldExample`: made-up digits, not the example's own, but for a personal number, which carries a check digit); every next day of a form is a later one. Fields the page calls optional, coupons and remarks are filled both times. It writes to the site, so a visitor run refuses it. An e-mail field is then sent with a text that is no address; a site that takes it like a real one is `wrong_email_accepted`. A field that counts something (`FormValues.counted`) is sent with -2 and, when the page says once how many are left, with one more than that (`wrong_number_accepted`); what is left must fall after a filled form was taken (`left_unchanged`, not judged while the page says it waits for approval). One more than a number field's `max`, and more money than the one balance on the page when that falls by what is paid, are `wrong_number_accepted` too. A form with a password and an address or user name (`FormValues.signsUp`) is sent by a signed-out browser (`BrowserSession.forgetSignIn`) with a new address each time, unless the page shows somebody signed in or a signed-in tester met it on a page that is no sign-up page (`AccountForms`: a database or a mail server has a password too); a tester who had signed in does so again afterwards; without its passwords it is `empty_form_accepted`, with another repeated password `password_mismatch_accepted`. When nothing was sent, a new line with the typed text says the form was taken. Last come values that are wrong on any site (`WrongValue`): a required name of spaces, letters for a telephone number or a post code, one and a half things or years, an address that ends at its `@`. A form turned down in the words of the program (`qty_max`, a stack trace) is `unexpected_result`, to be looked at. A form of one field that asks for a note and still holds what was typed once it is saved keeps that note: it may be cleared, and that is not judged |
| `form_trials` | no flow: fills in the form of the button `submit` on `page` with `valid` and then once per `trial_1`, `trial_2`, … (`refused`, `accepted` or `typed`, then the fields that differ, `shows:`, `hides:`, `changes: <label> by <number>`, `rule:`, separated by a bar between spaces), each on a freshly opened page, and compares by code what the site did (`FormResult`, shared with `empty_form`) and shows (`SiteNumbers` reads a number however it is written). Taking what must be refused or turning down what must be taken is `rule_broken` when the trial names a `rule`, else `unexpected_result` (INVESTIGATE), as is a missing text or number. A valid form is accepted when its answer, the words of `SiteWords.DONE` or a message whose class says success say so, else when it left a clear trace (`FormTrace`: a next step at another address, or new lines with numbers and typed values taken out); a trace counts against a bad value only when the page tells some other form apart from the valid one. Otherwise only `typed` trials and what a filter shows or hides are judged. A `shows` text that stood there before says nothing (`ShownBefore`). Values pass `ContactPolicy`; blanks are kept by `TrialValue`. Whose browser sends a form with a password is decided as for `empty_form`. `page` may name a button to press first, for a form that shows only then: `/bills press #pay` (`RunTrace.open`). Drafts write one step per form from the explorer's `FormTrials`. It writes to the site, so a visitor run refuses it |
| `record_checks` | no flow: makes a record with the form of the button `submit` on `page` (awkward signs in the name; plain words when the site refuses those) and finds it where the form leads or on `list` (default: the page the form stands on or beside). Compares the record's page, the list and the edit form with what stood in the fields when they were sent; edits the record, leaves the form unsaved, presses Escape in a dialog that says it can be closed; sends blanks, 300 characters, a number below zero, an end before its start and, where the page says names are unique, a name taken twice as new records. `record_wrong` (shown, kept or changed otherwise than typed), `edit_lost`, `rule_broken` (only by the page's own words or attributes; an end before its start without such words is `unexpected_result`, and a deadline is the end of a period only when both dates name the same thing), `wrong_number_accepted`, `unhealthy_page` (a server error) or `unexpected_result` (for a person: stripped tags, another number, a text cut in the list only). A record that stands in the list by its own code is kept whatever the requests say, also when none was seen; where none is seen, leaving the form unsaved is not tried. A record no page shows (approval, another place) is not judged, a field an editor hid is not filled in, and a note about one change need not be kept (`RecordForm.isAboutTheChange`). `leave_out: below_zero` skips the number that an `empty_form` step of the same form tries. No part is begun after 4 minutes or 60 % of the step's time; the summary names what was not tried. It also tries a bracket nobody closed, the same name twice (the second refused, both kept, or the very same form led to the first record again), a count of one in the plural, a fraction, a text taken out that comes back, a refusal that empties the form or speaks in the program's words (`RecordRefusals`, `RefusalWords`), a list wider than the screen or texts lying over each other because of a long name on three screens (`RecordPlaces`), and a sorted list that forgets its order after an edit or a deletion. A site that refuses signs is tried with plain words, then with one word (`petek-…`). The edit form is the one that holds the record's own name, opened from its row, by the link whose address names it, or from its own page (`RecordPages`), and a text typed there and cancelled must not stand in it again when it is opened anew on the same page; where the site keeps the name for good, another text typed into the record is changed instead (`EditForm.named`). A form under `/settings/<part>` is judged only when it comes empty and needs a text (`RecordForm.refusal`). Then it deletes its first record (`RecordRemoval`: only the one "Delete" button of the innermost row that shows the record's own code, and in the question that follows only a button that was not there before) and looks that it is gone. Last, on two or three more records of its own, an edit is given a name of blanks and then the name of another record (`RecordRenames`): the first is refused where a new record's is, the second must not push the other one out, and a refused edit keeps what was typed. Nothing else is changed or deleted; its other records stay with their mark. It writes to the site, so a visitor run refuses it |
| `wrong_login` | no flow: sends the sign-in form of the button `submit` on `page` empty, then with a wrong password for the tester's own address (a visitor: for one nobody has). In means the password field is gone, nothing was refused, and the page offers to sign out or the sign-in page leads elsewhere; that is `wrong_login_accepted` (the site's defect). A form gone without either is not judged. A tester who was signed in signs in again with the `login` flow. It sends forms, so a visitor run refuses it. Drafts write it before the gates, or last of all where testers open their own accounts, and not for a site that is not proved the owner's (`ScenarioRequest.readOnly`) |
| `double_click` | no flow: fills in the form of the button `submit` on `page` and presses the button twice, 120 ms apart, while the answers to writing requests are held back for 500 ms (`BrowserSession.doubleClickSelector`; the request itself reaches the site at once), then counts the rows of the list (`list`, default `page`) that show the form's text. Two alike are `saved_twice` (the site's defect). The second press is left out when the button is gone, disabled or covered. When no list shows the text it is not judged, and the summary says so. It writes to the site, so a visitor run refuses it. An amount of money is told by the numbers around it (`LineNumbers`): a balance that moves by twice what was typed was charged for both presses |
| `edit_form` | no flow: changes the first field with a number (else a text) beside the button `submit` on `page`, presses it and opens the page again. The old value on a page that reads exactly as before, although the site answered 2xx/3xx, is `edit_lost` (the site's defect); whatever shows the change afterwards is changed back and read again (up to three times), and a value whose return could not be seen is named in the summary. Where the address is made of the changed title, the form is looked for at the new address and behind the edit links of the page the change led to (`NewAddress`); only a field that holds the changed text itself is written to. `fields: numbers` leaves texts alone; `fields: own` changes only a field whose row, card or form (`FormField.beside`) shows a text of Pətək's or the tester's address (`OwnTexts`), and drafts use it on every page whose object they did not create. A refused change or a list in another order is not judged, and the summary says so. It writes to the site, so a visitor run refuses it |
| `search_form` | no flow: opens `page`, searches with the button `submit` for a word nothing has and for a word of the page's own list, and compares the page by code. The same list and no new text both times is `search_ignored` (the site's defect). Without a list of two or more links to objects of one kind, when the form opens another page, or when nothing was asked of the site, it is not judged, and the summary says so. A form with choices has each of its (up to three) selects tried first: a filter by an option that some entries name and others do not (`filter_ignored` when the list stays the same), and every sorting by price when each entry has one price (`wrong_sorting`). It types and clicks, so a visitor run refuses it |
| `list_checks` | no flow: works with the main list or table of `page` (`list`: its CSS selector; `instead`: more pages, whose lists are tried one after another in the time that is left when this one cannot be judged; `checks`: `counts`, `sort`, `filter`, `search`, `paging`, `state`, default all) and compares by code what the page says with its rows (`BrowserSession.listFacts`, `list-facts.js`; `ListView`, `ListOrder`, `ListValues`, `SortWish`, `ListTrials`). A column is out of order only when no rule a site could have used (several alphabets, natural numbers, surnames, a rank, the exact time of `<time>`) puts it in order, and words only when neighbours go up and down at letters all alphabets agree on; "newest" is held only to a date that says when the thing was made; prices of several currencies, months without a day and values beside words are not judged; pinned rows are left out; grouped rows, relative dates and fewer than three values are not judged. A filter is judged where every row shows which of its choices it is, a counter only where another counter of the same filter is right. While it works, `BrowserSession.holdWrites` stops every request that could change something, except those that ask what the page asked by only being opened (`ReadingBodies`: another page, order, search or filter only; never GraphQL), and opens no WebSocket (`HeldSockets`; a page that holds one open is left and opened anew without it, and a press after which nothing changed there is not judged). A page with a service worker and a trial that needed a stopped request are not judged; a stopped visit counter (`VisitCounters.probablyCovers`) is not missed as long as the list itself moved. A link or button that reads like a deed is not pressed (`ListActs`, on top of `UnsafeLinks`, the rule of the explorer), a filter form is sent only by its "Apply" button or its only one, and a row is opened only by the link that is its own name or says "View" and leads to an id or a name. A choice may also stand in a menu (the tester's own name is typed when the menu asks for one). What stands in the address is tried by itself (`ListAddressTrials`): a choice survives a reload and a visit to a row; choosing one thing does not forget another; going back to an earlier search shows that search's word in the field (told only when the field's own `value` attribute holds the newer word too: a browser fills in again what was typed last, and that is not judged); a page past the last one says that there is nothing (not judged when it has a sentence the first page has not); another choice and then the first one again, by the page's own links, shows every row that was there; `%` and `_` are signs like any other, and an accented word is found in the other case. A list with no rows yet is still asked what its address keeps, and where no list can be read (and none was named), a search that only opens the same page again is asked for the way back between two searches: a fault is told, all else stays not judged; records without a name stand apart from the order of names. A row is also searched by all of its name, blanks and signs included, where one word of it finds the row (`ListOddTrials`). A change is taken back as a visitor does it (`ListReturnTrials`): after Back to the same address, and after the search is emptied, the rows of before are there again; what differs is looked at once more 3 seconds later, and after Back only counts when a reload shows the first rows. Two open fields for a least and a most (`BrowserSession.rangeFilters`, `range-filters.js`) are given whole numbers from among those of the column they name (`ListRangeTrials`), never where a form leads to another page or Enter would press a button that does not say it applies something: rows outside the range or missing from it, a range typed the wrong way round and answered as if it were right, and `50,000` read as 50 on an English page are `unexpected_result`. Each pair has to name all of one heading and nothing else: "Price per m²" is not about "Price". Not judged: amounts with a unit (`$50K`), numbers that can be read in two ways, cards with two prices or a price they begin at, and fields that say something else than what was typed, or are gone, once the list is narrowed. Each difference is tried twice, each time on the list as it was at first; a list that differs between two loads is not judged. What the page's own words contradict is `rule_broken`; a search that misses a shown row (after up to three other words of that row do not find it either) or depends on capitals, or an order opposite to `aria-sort`, is `unexpected_result`. No trial is begun after 5 minutes or half of the step's time. A visitor run refuses it (it presses) |
| `basket_checks` | no flow: puts up to three things from the shop on `page` into the basket and compares by code (`BasketCheck`, `BrowserSession.basketFacts`, `basket-facts.js`, `OrderSums`): the thing, its price and the number on the basket; the sum of the lines, the tax by the percent the page names, discount, delivery and total; `+` and `−`, no more than the shop says it has, never fewer than one; -1 and 1.5 typed as a quantity; the right line taken out; an unknown code turned down in words and without a discount; the basket after a reload; a thing sold out; free delivery at exactly the sum the page names; an empty basket that costs nothing. What is wrong is `basket_wrong` (the site's defect). It takes out what it put in (what it could not is named), never pays or presses "Buy now", and does not begin when the basket held something before or shows neither a number nor that it is empty. Without a basket it can read it is not judged |
| `form_parts` | no flow: goes through a form in several parts from the button `submit` on `page` (`FormPartsRunFunction`): what was typed is still there after the form's own way back and the browser's, the last part shows each value under its own name and no password, and two quick presses do not skip a part. What is wrong is `parts_wrong` (the site's defect). It stops before the button that would send the whole form, and sends no part that asks for a card, orders, pays or ends something (`FormParts.refusal`); a value the last part shows in another way (a date in words) is not judged, and without a way back of its own only the browser's is tried |
| `suspicions` | the tester's AI on a leash: opens `page` and lets a `do` loop with one more tool, `suspect`, look for mistakes on its own (`SuspicionsRunFunction`; at most 7 minutes and `max_steps_per_agent` answers; `about` may say what to look at first). A suspicion is a `Claim` of a closed set of `Relation`s: `back`, `reload`, `rows_obey`, `finds`, `count`, `sum`, `breaks`. `ClaimCheck` makes the tester's own actions again (`MadeAction`: by what the element is called and where it stands) on the page opened anew, each on a page that stands still, and looks the claim up (`RowClaims` over `ListView` and `ListValues`). Wrong twice in the same way is `unexpected_result` (INVESTIGATE); whatever cannot be told for sure (a value nobody chose, a comparison no used control names (`ClaimWords`), a list with more pages, a cut text, a request that was held back) is not judged, and the model's own words never are a finding. Writes are held back as for `list_checks`; nothing is attached, and a button that deletes, ends or signs out is refused, and an address that may do something (`ListActs.asksForDeed`) is not even asked for. A visitor run refuses it. See ADR-0016 |

Every page a run function opens is read only after it has drawn itself (`awaitDrawn`: the page's own calls are answered and it shows something, 4 s at most; a page that keeps a call open is ready once it stands still for a second). A `page` argument is a path key, a path, or `/list>/objects/*`: the first such object `/list` links to, for pages whose address no draft can know (`RunTrace.open`).

When `login` fails before anything was typed and no sign-in field is shown, an old session may be open: unless `session.user_name` shows
this very tester (`OpenSession`), `FlowRunner` clears the session (`forgetSignIn`) and plays the flow once more.

`Placeholder.render` is the one place that turns `{name}` into a value and `{{name}}` into the text `{name}`; the campaign renderer,
flows, the AI's placeholders and the explorer's login use it.

The defaults (`TargetProfile.DEFAULT_FLOWS`) are the contract flows, written against the profile's selector keys, so the
fake target needs no flows and a campaign that overrides a selector changes them too. A flow is a list of steps
(`goto`, `fill`, `select`, `check`, `click`, `press`, `hover`, `back`, `flow`, `click_if_visible`, `wait_for`, `expect_url`, `email_link`, `email_code`,
`phone_code`, `read`, `set_shared`, `if_visible`, `save_session`, `account_created`, `assert_identity` and `journey`, a
small state machine for sites whose next page depends on the account: e-mail code, phone code, login page; and `pause`,
a plain wait of at most 60 s; and `upload`, a file of `PETEK_UPLOADS_DIR` attached to a file field or the button that
opens the file chooser, the same folder the AI's `upload_file` is limited to by `UploadFolder`). A flow whose name is none of the six above is a *brick*: a scenario step runs it by name
(`run: create_ticket`, args as `{args.<param>}` of its `params`), through `RunFunctionRegistry.find` and
`BrickRunFunction`, without the AI; its failure is `flow_failed` unless the step names a reason. The validator checks
brick names (a misspelt built-in flow such as `logn` is an error, a built-in run function's name is taken), params and
args, and warns about a brick no step runs. Each step is
one RUN step in the evidence; overlays listed under `dismiss` are clicked away before every step; a failing flow keeps a
screenshot of that moment and reports the step's own `fail: {reason, message, error}` or names the flow and the step.
A `wait_for`, an `expect_url` or a journey page whose failure names an `error` element ends early once that element
shows a text that was not there before the click and has stood unchanged for 2 s, unless the page still awaits an answer
(`SaidError`, `NetworkObservation.pendingCalls`).
Selectors are profile keys or literal CSS/Playwright selectors. Values are templates rendered by the harness:
`{self.*}` (with `first_name`/`last_name` split from the display name), `{shared.*}` (awaited until another tester
publishes it), `{vars.*}`, `{campaign.company}`, a brick's `{args.*}`; `{self.password}` only in `fill` values, never shown (`***`), never in
anything sent to the LLM. `{api}` in campaign paths is replaced by `target_profile.api_prefix` when the file is loaded;
a full address there (an API on its own host) is called only by `http_status`, after the run's start checked that
host like the target (production policy, ownership proof; `Campaign.apiOriginInUse`).
Test mail can come from Mailpit or from the target's own test API (`TestApiMailbox`; `PETEK_MAIL_SOURCE=mailpit|test-api`,
chosen in `AppContainer`), and an e-mail link can be picked by the site's own pattern (`set-password\?token=`). The
`/test/...` API (oracle and test-API mail) is addressed at `PETEK_TEST_API_URL` when it is not on the target's origin
(e.g. a separate `api.` host), else at the target; `petek doctor` checks whichever inbox is configured.

`scenarios/contract-demo.yaml` is the campaign for the contract site (fake target, e2e); `docs/examples/company-portal.yaml`
describes the company portal.

## Capacity advice (`petek capacity`)

`features/capacity` answers "how many testers can this machine run?" and nothing ever enforces the answer.
`SystemHostResourceProbe` reads total and available memory (`/proc/meminfo` `MemAvailable`; under cgroup v2 memory
limits the smallest `memory.max` and the smallest headroom `memory.max − (memory.current − inactive_file)` on the way
to the root; the JVM's `OperatingSystemMXBean` elsewhere, with macOS `vm_stat` free, inactive and speculative pages as
the available memory, since the JVM's "free" leaves out the file cache) and the usable cores. `CapacityAdvisor` keeps a
reserve of `max(2 GiB, 15 % of total)` free, fits testers into the rest at `bytesPerSession` each plus one
`bytesPerBrowser` per `contextsPerBrowser` sessions (browsers counted whole), bounds the CPU at 6 sessions per core
(agents mostly wait for the LLM and the network), and recommends the smaller bound, at least 1. Without a
measurement it uses documented estimates (180 MiB per session, 350 MiB per browser); `--measure N` opens N real
sessions through the `BrowserEngine` and measures the memory growth of the browser and driver processes (`Pss` of
`/proc/<pid>/smaps_rollup` over the JVM's descendants). The notes always add that LLM throughput
(`PETEK_LLM_CONCURRENCY`, by itself up to 24, lowered while the provider rate-limits) limits how fast testers act, not how many can run. `run`
computes the fast estimate first and only warns when the campaign asks for more; `plan` prints it as information.

## Scenario catalog and triage (Faza 7)

`features/scenarios` keeps every campaign text the owner works with as an immutable, numbered version and turns a
finished run's surprises into explainable verdicts. The web panel (Faza 8) is built on its use cases.

- **Versions.** `ScenarioCatalog` imports files, stores drafts (from the owner, the explorer or triage), approves,
  freezes, lists, diffs and exports. Every version must load and pass the campaign validator, exactly as `petek run`
  would. `DRAFT -> APPROVED -> FROZEN`: approving supersedes the previous `APPROVED` version of the name
  (`SUPERSEDED`), a `FROZEN` baseline never changes again, and only `APPROVED`/`FROZEN` versions run by default. The
  SQLite schema enforces the invariants itself (one approved version per name, immutable text and frozen rows).
  Texts are exported byte-exact, so a run's `campaign_hash` points back to the version it executed.
- **Surprises.** Per actor and scenario step, a run's `report_problem` steps, failed concluding steps and findings
  form one surprise with all of that actor's evidence. `permission_denied` in a main step (an expected refusal: the
  agent's own `permission_denied`, or any problem it reported in a step whose assertions test the refusal with
  `not_visible` or `http_status` 401/403; the orchestrator records both as `permission_denied` and the assertions
  decide, see ADR-0007), the
  losers of a race whose `only_one_succeeds` passed, environment failures (`mail_unavailable`, `llm_unavailable`)
  together with the checks run after the action they broke, and receivers whose `wait_for` timed out for an event
  nobody published (the emitter's failure is the surprise) are listed as ignored instead.
- **Triage.** `TriageRunUseCase` works on finished runs only and asks the LLM one structured question per surprise
  (redacted evidence facts plus the scenario YAML, both marked as data) and validates the answer in code:
  `SYSTEM_BUG` (the target is wrong), `MODEL_GAP` (our knowledge of the site is wrong), `SCENARIO_BUG` (the scenario is
  wrong). Each verdict links only to the steps, artifacts and findings the question showed. A proposed change is a
  list of exact text edits; it is kept only if the edited YAML passes the campaign validator and keeps the campaign's
  identity settings (the target also as written, since `PETEK_TARGET` hides it once loaded), otherwise it is rejected
  with the reason and the verdict stays. The usable changes of a run become one `DRAFT` (source `TRIAGE`, parent = the
  executed version) for the owner to review as a diff; a later execution of the same run (deferred or retried
  questions) builds its draft on top of that one, so the newest triage draft of a run carries all of its changes.
  Re-running triage resumes: decided surprises are not asked again.
## Web panel (`features/dashboard`)

`petek` with no arguments serves the panel on loopback (`PanelCommand`). `CliSession` finds the configuration:
`--env-file`; `.env` in the working directory; the environment alone when it sets `PETEK_TARGET` (CI); else the owner's
workspace, `$PETEK_HOME/workspace/.env` (`PETEK_HOME` defaults to `~/.petek`), whose relative paths (evidence,
scenarios, target profiles) resolve inside it. Without any, the setup page (`SetupServer`, `PanelSetup`) asks for the
site (rule 12) and writes the workspace's `.env`, so a bare `petek` finds it from any directory afterwards.

The page opens on **Quraşdırma** until the owner marks it done once. `PanelReadiness` (`PanelReadinessAdapter` in the
app) shows the site, the configuration file and the configured AI without contacting anything, and checks each part
when the page asks: the site answering (`TargetReachability`), its ownership (`SiteOwnership.check`, or `verify` for a
fresh look that remembers a proof it finds) and the AI answering `petek doctor`'s tiny request through its own client.
The tester count set there is the instruction screen's (`P.testers`). The AI is chosen there too (`aiOptions`,
`chooseAi`; `/api/readiness/ai-options`, `/api/readiness/ai-choice`): the choice (provider, and the model, endpoint or
key only where that provider needs one; a blank key keeps the file's) is written to the configuration file, the
configuration is read again, and `AppContainer.refresh` takes its AI settings and target profiles, nothing else; the
container's `SwitchableLlmClient` sends the next calls to the new client, so the panel is not restarted. A choice the
environment would override is refused and the file put back; the AI is not switched while an exploration, a test or a
run is going.

The sites the panel knows are on the instruction screen's **Saytlar** card (`PanelSites`, `PanelSitesAdapter`;
`/api/sites`): the panel's own site and every target profile, each with the settings a run there takes
(`TargetProfileConfig.forTarget`: test API, mail, accounts); "Seç" makes one the form's target. A new site is written
as a small profile `targets/<name>.yaml` (address, and only what the owner gave: mail source, test API address, the
token as a `${PETEK_SITE_<NAME>_TOKEN}` reference) with the token itself in the configuration file; the configuration
is read again and `AppContainer.refreshTargets` takes its profiles, nothing else, so a run or an exploration there uses
them at once. The panel's own site, a site or name already known and a production host are refused; a profile or a
configuration that does not load puts both files back. `PETEK_TEST_TOKEN` stays with the panel's own site: a profile
of another site that names no token of its own has none.

**Test et** (Faza 25.3) is the main path, the same on three faces: the instruction screen's button (`POST /api/test`,
`GET /api/test`, `POST /api/test/cancel`), `petek test` (`TestCommand` over `PanelCore`, exit code by the run's
result, 4 when this machine could not carry the run) and MCP `test_site`/`get_test`/`cancel_test`. `PanelTestFlow` (`PanelTestFlowAdapter` in the app) chains the
ordinary panel operations: it starts the exploration (`PanelExplorerAdapter.begin`), waits until that exploration has
let go of its sessions and browser, drafts from that exploration only (`PanelScenariosAdapter.generateFor`, never an
earlier one), approves the draft and starts the run on the same site with the form's tester count
(`PanelRunsAdapter.launch`), and ends with the run (`FINISHED` with its result, or `STOPPED` with the reason: an
exploration that failed, was stopped or saved no model, an invalid draft, a refused or aborted run). Its rules are the
parts' own (target policy, reachability, the ownership proof before anything is written, one exploration and one run
at a time); one test at a time, and `cancelTest` stops the part that is going. One run at a time holds across
processes too (the owner's decision of 2026-09-30): every run, whether the panel, `petek test`, MCP, the explorer's
session setup or `petek run` starts it, holds the operating system's lock on `<evidence>/run.lock` (`RunLock`), whose
text says who holds it; a second one is refused with that (the panel's `PanelConflictException`, `petek run`'s exit 2),
and the lock goes with its process, so a crash leaves none behind. The form's team is optional
(`PanelInstructions.roles`, `registration` and `departments`): with the page's automatic split nothing is sent, and the
draft takes the roles, ways in and departments the explorer saw (Faza 25.1–25.2). Regenerating the text of a superseded
version makes a new draft instead of returning the one that can never be approved again.

`TesterLimit` (app/panel) asks this machine's capacity before the exploration: a number nobody asked for is brought down to what it
carries, and asked again before the run; one the owner wrote is refused at once (`TooManyTestersException`; `petek test` exits with 4) unless
`--over-capacity` or `PETEK_OVER_CAPACITY` allows it. The guard at the start of every run stays.

While the run goes the explorer goes on (Faza 18, the owner's decision in `LINK_ONLY_SWARM.md` §0.8):
`PanelExplorerAdapter.begin(..., continueFrom)` starts an exploration seeded with the model the run's scenario came
from (`ExplorationRequest.seed`, `SiteModelAccumulator.seed`): its pages are opened for their links but not asked
about again, the page budget counts only new pages, and it submits nothing (no trial touch). When the run ends it is
stopped too (`endWithRun`), and if it found pages or actions the seed did not have, the next run's scenario is drafted
from its model, a new version of the same scenario waiting for the owner's approval (`TestFlowView.nextScenarioId`);
the run itself never changes. Explorations have their own browser engine, so the two never close each other's pages.

## Tester isolation

Only the orchestrator sees more than one tester. Each agent owns one browser context on one confined thread, reads
only its own `Identity`, and knows the others as `Colleague`s (name, role, e-mail, department, registration — no
password, no phone). What testers share (`SharedRunState`: `company_id`, `company_code`, `invite_link:<email>`) is
write-once: the first publisher wins and a different later value is refused, so nobody can change what the others act
on. `{last_id}` is the step's own object only: the one the actor waited for and, in its checks, the one it emitted —
never an object a colleague created concurrently in the same step and never another step's object; with no id it is a
template error, not a fallback (Faza 24.6). Another step's object is `{event.<name>.id}`. `{pass}` marks a text with
the execution of the steps it belongs to (`<run tag>-<n>`: the first pass, a later wave, the account swap), following
the step's own event like `{last_id}`, so a text published again is never taken for the earlier one. `{date.today}`, `{date.plus_<n>}` and `{date.minus_<n>}`
are ISO dates counted in days from the day the run started (`RunState.today`: the harness clock in this machine's time
zone, read once, so a run that goes past midnight keeps one date); flows get them through their arguments. The campaign validator lets
only the admin run `register_owner` and `seed_company`, requires exactly one emitting step per event name, refuses
`{last_id}` in a step without an event of its own, and lets several testers emit an event others depend on only in a
race. Evidence, events
and receipts are attributed by harness state, never by the model. The full table and the scale proofs (5 000 testers
through the orchestrator, 60 real Chromium contexts) are in `docs/requirements/R01-concurrent-multi-agent-testing.md`.

## Explorer (`features/explorer`, PLAN.md Faza 6)

The explorer builds a model of a site it has never seen and turns it into a campaign draft; the panel's "Kəşfiyyat"
screen (`PanelExplorerAdapter` in the app) drives it, one exploration at a time.

- **Site model.** `SiteModel` holds pages (forms and fields), actions (`ActionKind`: register, login, create, approve,
  …), roles, realtime observations, unknowns and findings; every element carries its `Provenance` (`OBSERVED` from the
  page, `INFERRED` by the model; an action the model proposes on a field one fills in is kept as `OTHER`, since what
  sends the form is the action, so no test idea or trial touch is built on a field). Models are versioned per target (`SiteModelVersions`), every exploration is an event
  log (`ExplorationEventLog`, replayed after a restart), both in SQLite (`SqliteExplorationRepository`);
  `CompareExplorationsUseCase` diffs two versions (`SiteModelDiff`: pages, forms, actions added, changed, gone).
- **Page budget.** `ExplorationBudget.maxPages` is a limit per pass, or with `wholeRun` one of the whole exploration, counted in
  URL patterns whoever reads them. `CrawlPass.run(pages)` reads a pass's share, `goOn(pages)` what the others left; pages outside
  the target's own path wait for the second round. `petek test --max-pages` sets it (`PanelBudget.wholeTest`), and the
  exploration that goes on during the run gets only what is left.
- **`robots.txt`.** `RobotsFileReader` follows up to five redirects on the site; a `4xx` closes nothing. When the answer is a server
  error, none at all or a redirect elsewhere, only the first page is read and the model is marked partial. Before a full run on
  a site open for testing the app reads the file too (`RobotsFile`, also on another host), and an unknown answer stops the run.
- **Three-phase walk** (`ExploreSiteUseCase`, budget `ExplorationBudget`: pages and minutes). `ANONYMOUS` always
  runs, through a `ReadOnlyBrowserSession` that cannot type or submit and presses a button only to look behind it, while the browser lets no request out that writes (`lookBehind`); `CrawlPass` follows same-site links
  under `LinkPolicy`, `RobotsRules` and `UrlPatterns`, marks pages a 401/403 or a redirect to sign-in denies, and only
  reads the sign-in and sign-up pages. `ROLE_BASED` walks with the logged-in sessions the caller opens per role once
  the visitor's walk is done (`RoleWalkSource`, with the site as that walk saw it); the panel's sign-in chain may get
  them from `TestCompanyRoleSessions`, a setup-only campaign (owner sign-up, seeding, one manager and one employee
  joining, by run functions over the site's own target profile from the scenario catalog) whose company is torn down
  when the exploration ends, but only where the site has companies: the profile's `tenant: company`, or a form to join
  by invitation or company code that walk saw (`GateMaps.joinPages`, Faza 25.1). `TRIAL_TOUCH` (`TrialToucher`) submits harmless actions only with the
  owner's "Sınaq toxunuşu" and a target the `TestTargetCheck` confirms as test data (`OracleTestTargetCheck`: the test
  company is `is_test`; on a site without companies `ExplorerAccountTestCheck`: the explorer's own account, signed up in
  this exploration, on the configured site whose ownership is proved or local; 2026-09-30), and never touches login, sign-up,
  verification, password or file forms. The pages of the objects it created are then read as every role
  (`CrawlPass.look`, read only): approving, rejecting or assigning is offered only on an object that exists, and the
  lists were empty while the roles walked. Without sessions the last two phases are skipped and the screen says why. The
  site's kind (`SiteKinds`) and its gate (`GateMaps.of`) are read from the visitor's pages only, whatever the roles saw
  inside.
- **Reading a page.** Code first: `HtmlScanner` (links, forms, fields, buttons), `PageHeuristics`, `FormClassifier` and
  `Keywords` (English, Azerbaijani, Russian and Turkish). Then one structured LLM question per page (`PageAnalyst`,
  `PageAnalysisProtocol`: purpose, actions, unknowns, and for the forms of at most `maxFormQuestions` pages a second one (forms behind a button included: `OpenedForms` presses it with `BrowserSession.lookBehind`, which stops every request that writes, `HeldWrites`),
  `FormTrialsProtocol`: valid values and trials with what must follow, kept only when the fields, options and quoted rules are really
  there; problems whose quoted text code finds on the page) over a `PromptRedaction`-cleaned snapshot; the answer is
  validated in code and merged by `SiteModelAccumulator`. Unknowns are questions to the owner; answers are kept per
  site in the app's `AnswerBook` and ground the next exploration and the drafts.
- **Forms and addresses.** `DomPlace` counts the headings and lines before an element (`section`) and names the test ids and ids
  around it (`within`): `LooseForms` splits forms by the first, `PageHeuristics` tells equal names apart by the second. `form-fields.js` splits them for the run
  functions, on purpose only at a button that surely sends (its list is held against `LooseForms.maySend` by `LooseFormsTest`): a form cut in two by "Change photo" would never be filled in whole.
  Of several buttons `FormClassifier.mainButton` takes the one the page marks primary, else the first that is not for less than the
  form ("draft", "preview", "only", "another") and does not cancel.
  `PageModel.example` keeps a concrete address with its query when no link without one was seen, never one with a secret in it;
  `PageModel.address` is what drafts open, `urlPattern` stays the page's identity. `FormModel.seenBy` holds the roles that were
  shown a form.
- **May this form be sent?** `MaySend` is the one answer (open administration page, irreversible words, `NotOurs`); the question
  about a form's rules, the trial touch, record checks and the draft's form trials ask it.
- **What was there before the run stays.** `NotOurs` names the forms a draft never sends and the explorer never writes trials for:
  a field of the form held words when the page was opened (`FieldModel.prefilled`) and the form edits rather than adds, an
  administration page's settings, and a new password, user name or e-mail address for the account in use. The draft lists each as
  skipped with the reason.
- **From model to campaign.** `TestPatterns` derive `TestIdea`s per action (happy path, permission, race, realtime,
  boundary, idempotency); `GenerateScenarioUseCase` with `ScenarioComposer` writes a campaign (`CampaignYamlWriter`:
  fixed setup, then the ideas as steps, `target_profile` paths, selectors and id sources, no flows) that must pass the
  campaign validator and is stored as a `DRAFT` in the scenario catalog for the owner's review. A draft writes the
  `maxIdeas` (10) most important action ideas, dealt in rounds over the site's subjects (`IdeaSelection`: `/tickets`
  and `/tickets/{id}` are one subject, and a subject gives an idea of a pattern it has not given yet first), so one
  page's many ideas do not take every place; ideas code carries out alone get three times as many. What the owner's
  instructions ask about comes first (`AskedArea`: pages whose address they give, then those their telling words point at;
  an address in a sentence that says what to leave alone is followed by no link and used in no step, `Instructions`, `AskedArea.allowed`); the crawl follows links to that part first too. When the instructions give addresses, the first round of every pass reads only
  pages under them, and the places that are left are shared out after it. An administration page gets record and list steps only
  when its address was given. An idea the composer cannot write gives its place to the next one.
  Sign-up and sign-in ideas take none of those places (the setup does them), and every idea the limit cut is kept with the draft as skipped and named in its `coverage`, so the run's
  report says what was not checked.
- **Checks of lists and records in a draft.** `ListPages` picks the pages that get a `list_checks` step: one per URL pattern, at most 8,
  those with a filter, a search or a button that sorts first, then tables (`PageModel.table`, seen by `HtmlScanner`), then plain
  lists; `/projects/{id}` with a table is opened through the list that leads to it. A list no step works, for want of a place or of
  time, goes to a step of the same role as its `instead` (`SpareLists`, at most two a step). They come first among the main steps, before
  the scenario writes into the lists. `NewRecordForms` picks the forms that make a record (kind CREATE, or one that adds a rule to a list kept in the settings, where the owner gave that address and the button or the address speaks of rules, patterns, tags or labels, or the text asked for is a rule or a pattern; a text to name it by, not
  `NotOurs`, and passed by `AboutOthers` in the browser's domain, the one rule `record_checks` asks at run time too). `AboutOthers`
  refuses what is about people, money, messages, bookings or connections by its page, its button or its fields (a message, but not
  "a note about this page update" beside other fields; any e-mail, phone or user name), and then wants evidence that a record is made: a button that saves or adds, an address with a
  word for making, or a list of such things. What it refuses is named in the draft's `coverage`. One form is taken for each action
  path and set of fields; an address that says nothing (`/`, none) is told apart by the things of the page. A form whose address goes
  on after the word for making (`/new/main`, `/new/docs`) is one form in many places. Those under the target's path, on or behind a
  button of the page that lists the things, with a list that leads to the record and on a page of their own come first, one of each
  area before a second of any; more fields only break a tie. Up to five get a `record_checks`
  step after the steps of the ideas and before the checks of the pages. A read-only draft has neither.
- **What a draft does not decide.** `MaySend` is asked by the trial touch, `form_trials` and `record_checks`: nothing that cancels, ends or
  gives back something is pressed (`EndingWords.cancelsAnything`, whatever it cancels), and approving, rejecting, assigning or closing
  is done only to an object the draft itself makes. The words of the button and the last part of the address decide
  (`MaySend.decides`), as a comment field beside "Approve" makes a form of kind CREATE of it. On the page of one thing a button is
  pressed only when it adds, sends or answers something (`MaySend.mayChangeTheThing`): "Suspend" and "Check out" are left alone. The draft's `coverage` names such a form with the reason.
  `ScenarioSettings.forSteps` gives two minutes per step up to 60, plus 5 for each list and 4 for each record check, 90 at most;
  each `suspicions` step adds 8 minutes of its own to that (`SUSPICION_MINUTES`).
- **Findings.** `ExplorationFinding` (`FindingKind`, `Severity`) records what the walk itself noticed, e.g. leaked error
  text, and is shown with the model. Messages of the browser are compared by `MessageKeys` (core), and one message is one finding
  with all its pages (`recordMessage`, `ExplorationFinding.otherPages`). `CrawlPass` keeps the findings of a guessed page back until
  some page links to it. `site_health` keeps each message as a `site_health: page message` record (`PageMessage`), from which
  `ThreeSourceJudge` makes one `SITE_CHECK` finding for all testers and steps, under the first tester that met it; a part of a
  failed check is never read for a tester's failure key (`ExpectedOutcomes.isToldByCheck`). A finding that quotes an error of the
  page's own program adds what that means for a reader (`ScriptErrors`); what stopped working is not compared, and not claimed.
  When a check's record has no room for every problem, all of them stand in a `LOG` file beside it (`RunTrace.noteProblems`).
- **Sign-in chain** (PLAN.md Faza 10, 17; R07): the explorer signs in along the profile's `sign_in` order (a test
  company where the site has companies, the owner's accounts, its own sign-up with the gate the visitor's walk
  mapped), falling back to the next; each attempt is an activity line of the exploration (`SignInChain`,
  `ExplorationTracker`), not an evidence event. Testers pass the gate by code (Faza 18), not through this chain.

## Decisions taken for the MVP (answers to the plan's open questions)

| Question | Decision |
|---|---|
| Invitation or company code? | Both, per tester. `campaign.registration` splits the non-admin testers (by default half by invitation, never fewer than the managers). Managers always join by invitation: the `/join` form has no role field, so a company-code sign-up becomes an employee on the target. The validator therefore requires `registration.invite >= roles.manager`; the invitations left after the managers go to employees (seeded, spread over the departments), and company-code identities are employees only. Each identity carries its `RegistrationMode`, and `register_and_login` follows the matching flow. |
| A site without companies? | `campaign.tenant: none` (Faza 13): `roles` names the site's own roles (`{editor: 2, reader: 3}`, any lowercase key), departments are optional, and `registration` deals the testers to gates (`self`, `login`, `guest`; omitted, everyone signs up). `register_owner`/`seed_company` are refused, the prompt carries a short test context instead of the company roster, and a `login` tester takes an owner's account of its role from the target profile: its e-mail repeats in every run that signs in with it (the e-mails Pətək generates never repeat across runs) and its password stays in the profile and the run's plan, never in the `identity` table (R04). Oracle checks without a test API (`PETEK_ORACLE=none` or a profile's `test_api.mode: none`) are "N/A (no oracle)"; a profile may move the test API's own paths (`test_api.paths`). Explorer drafts follow the profile's `tenant`, else companies only when the explorer saw the site's own way into one (a join form taking an invitation or company code, and a signed-in role handing them out) and the test API can seed it (`GateMaps.tenantFor`, Faza 25.1); a test API alone is for oracle checks and teardown. |
| More testers than one machine or one IP carries? | `campaign.wave_size` splits the testers into waves (`Waves.plan`): each opens its browsers, runs every step with its own testers and its own event bus (a live event never crosses waves) and closes them before the next. A tester whose role nobody else has (the company's owner, a single manager) is a resident: live in every wave (`wave_size` + residents browsers at once), its setup steps run in the first wave only, and the events of setup steps are carried to every later wave's bus; a step the residents do alone runs again in a later wave only when it emits or waits for an event of a main step (so a race between the owner and the only manager on a setup object is not run twice on a decided object), and a receiver of an event published in an earlier pass (a carried setup event, or one read in the swap) checks its text as shown, with `latency_max` not applicable, instead of timing a delivery long past. The racers of one race step share a wave when they fit in it (a race larger than `wave_size` is split, and said beforehand), and every role is dealt into the waves in turn, so each wave has its share of managers and employees (Faza 24.11). A receiver whose wave has no tester of the step that emits its event is skipped at once (`emitter_absent`; in setup the tester is left out of the later steps instead, never counted as set up), a race whose racers all are is not judged, and a `wait_for` step no wave could check is `not_covered`, a failure of the run; `petek run` and the panel say beforehand which receivers the waves leave without an emitter and which races are larger than a wave (Faza 24.1, 24.7). `PETEK_PROXIES` is used only on a site whose owner proved it is theirs or a local one (`RunOptions.ownSite`; a visitor run on an unproved site goes out from the machine's IP and says so): it gives the residents the first proxies and the testers of each wave the next, a swapped account keeps its own, and with fewer proxies than live testers the run does not start. Without proxies, an action the site answered with 429 is `rate_limited`, an environment gap, not a site bug. A crashed browser context is restored with the same identity and its storage state (`RestoringBrowserSession`). |
| Which real-time mechanism? | Detected automatically; Pətək does not depend on it. Latency is measured in the DOM (t1 − t0): t0 is the emitter's write as its page saw it, t1 the moment the text appeared on the receiver's page, which watched for it from before the write. The transport (WebSocket, SSE or polling) is detected from network traffic and shown in the report. |
| Does the backend store "read" receipts? | Yes (confirmed). The `receipts` oracle assertion is part of the default campaign. |
| LLM provider? | Whatever AI the owner has, no vendor preferred (ADR-0008, R09): `PETEK_LLM_PROVIDER=auto` resolves, with a reason `doctor` shows, from an explicit value, then settings and API keys in the environment (`PETEK_LLM_BIN`, `PETEK_LLM_BASE_URL`, OpenAI, Grok, OpenRouter, Gemini, Anthropic keys), then the project's AI markers (`AGENTS.md`, `GEMINI.md`) when that CLI is installed, then the known agent CLIs on `PATH` and Ollama; the other CLIs found are fallbacks; nothing found is `none`, whose calls say how to set one up |
| How many testers? | Any number: there is no fixed limit (30 was only the first campaign's size). Agent ids grow past `a99`/`a999`, identity names never run out, browsers are sharded by load. `petek capacity` recommends a maximum for the machine; a run above its memory bound stops before a browser opens unless the owner allows it (`--over-capacity`, `PETEK_OVER_CAPACITY=true`). |
| Browser dialogs? | Accepted (OK / leave page; a prompt gets its default text) and recorded as evidence with type, message and time; the model sees them in its next turn. |
| How does Pətək fit a site whose flows differ from the contract? | The campaign describes them: `target_profile.flows` (defaults: the contract), selectors by key or literal, `local_storage`, `dismiss`, `api_prefix`, `campaign.pacing`. The run functions execute flows by name; a new site needs YAML, not code. |
| May a production site be the target? | Only with the owner's explicit `PETEK_ALLOW_PRODUCTION=true` for the hosts in `PETEK_PRODUCTION_HOSTS` (none by default), and only once its ownership is proved (ADR-0012); a pre-launch site without customers is the usual case. A staging copy with the test mode stays the recommended target. |
| Real accounts and a real inbox? | Later (PLAN Faza 8): a "bring your own accounts" mode with a real inbox read over IMAP. |

## Security

- **Secrets.** `.env` is git-ignored. Secrets are wrapped in `Secret` and never logged. The LLM never sees passwords
  or tokens: it types `{self.password}` and the harness substitutes it.
  A typed secret is masked wherever a page shows it, in any field and in the text, so an account whose password is
  its own login has that login masked too; `petek doctor` names such an account (by role and site) so the owner can
  give it its own password.
- **Target policy.** Hosts listed in `PETEK_PRODUCTION_HOSTS` are refused unless `PETEK_ALLOW_PRODUCTION=true`; the
  refusal names both variables. Oracle deletes require `is_test=true`.
- **Testers stay on the site.** A tester may be only on the target's host and the hosts the owner allowed
  (`allowed_hosts` of the target profile, `PETEK_ALLOWED_HOSTS`): `navigate` elsewhere and any action inside a frame of another host are invalid decisions, a page
  that a click or redirect took away is brought back before the model sees it (`off_site` when it keeps leaving), and
  every browser context answers a navigation to a production host with `204` (the tab stays) and aborts a write there
  (`SessionOptions.blockedHosts`). A typed e-mail address or phone number must be the test team's (`ContactPolicy`).
  The AI's `press` takes only a named key or a Control/Alt/Meta shortcut (`PressKeys`), so that check cannot be
  bypassed by pressing an address one character at a time.
- **Dialogs.** A dialog's message is masked for secrets the session typed before it reaches the evidence or the LLM.
- **AI command-line tools.** A tool is started via `ProcessBuilder` with an argument list (no shell) in an empty
  temporary directory; its arguments are the owner's (`PETEK_LLM_ARGS`), the code holds no vendor-specific flag.
- **Supply chain.** Dependencies are pinned in the version catalog. The Gradle distribution is checksum-verified.
  Mailpit is pinned to a version and bound to 127.0.0.1.
