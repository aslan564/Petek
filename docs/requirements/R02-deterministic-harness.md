# R02 — Code decides: harness clock, code-evaluated assertions, action whitelist, `run` vs `do`

**Status:** Implemented · **Plan:** Faza 2, 4 · **ADRs:** 0003, 0004, 0007

## Requirement

The AI never measures time, never judges pass/fail and never performs an operation the code does not know. Anything
deterministic is executed by code (`run`); only what needs judgement is delegated to the model (`do`), one whitelisted
action at a time. The result of a run must be worth the same whatever AI produced the decisions.

## Why

This is what makes Pətək a test tool rather than a chat: verdicts are reproducible, auditable and independent of the
model's mood or vendor. It is also the precondition for bring-your-own-AI (R09).

## Architecture

- **Clock.** `HarnessClock` (`core/domain`) pairs a wall `Instant` with `System.nanoTime`; every t0/t1, step duration
  and latency comes from it (rule 1).
- **Assertions.** `features/verification` evaluates typed assertions in code: `visible_text`, `not_visible`, `count`, `saved_once`,
  `download` (the files the page gave since the step's action began, 2026-12-30),
  `latency_max`, `http_status`, `only_one_succeeds` (from each actor's own mutating requests) and `oracle` (rule 2).
- **Whitelist.** `features/agent` defines `AgentAction`; the model answers one structured JSON decision validated by
  `DecisionProtocol` against a JSON schema and the whitelist; anything else is rejected and retried, then failed
  (rule 3). New operations are code changes, never prompt changes. One decision is one action, except `fill_form`:
  up to ten fields of one form and an optional submit click in one answer, each field checked like its own `type`
  before any runs, executed one by one, recorded as its own step with a screenshot, and stopped at the first failure
  or page change. It still counts as one decision of `max_steps_per_agent` (2026-12-07). `pause` only waits (a passed
  step, never a loop); `campaign.pacing.action_gap_ms` spaces a tester's requests and a `429` answer is waited out
  (5 s doubling to 60 s) before the next decision, by the harness, not the model (2026-12-07), also when it comes from the
  site's declared API on its own host or without CORS headers (2026-12-23).
- **A site that has said no.** A flow's wait whose `fail.error` names the error's place ends once a new text has stood
  there for 2 s, the success sign is still missing and the page awaits no answer (`SaidError`, 2026-12-23); in doubt it waits to its timeout.
- **`run` vs `do`.** `RunFunction`s (`register_owner`, `seed_company`, `register_and_login`, …) execute the target's
  flows as data (`TargetProfile.flows`, `FlowRunner`) with no model involved (rule 6); `do` steps go through
  `AgentLoop` with a numbered page snapshot and a loop detector that keys each action by the page it was chosen on
  (`RepeatedStateLoopDetector`: the same action on an unchanged page three times within six decisions is a loop, the
  same click on pages that change is progress; Faza 24.8).
- **Structured output.** `LlmClient` (`features/llm`) requires a response schema on every call; parsers validate in
  code, so a weaker or different model cannot widen what an agent may do.

## Modules and key types

`core/domain`: `HarnessClock`, `HarnessTimestamp`. `agent`: `AgentAction`, `DecisionProtocol`,
`JsonDecisionProtocol`, `DefaultAgentLoop`, `LoopDetector`, `RunFunction`, `RunFunctions`, `FlowRunner`.
`verification`: `AssertionEvaluator`, `DefaultAssertionEvaluator`, `RaceEvidence`, `RaceVerdict`. `campaign`:
`Flow`, `FlowStep`, `TargetProfile`.

## Verification

- `agent`: `JsonDecisionProtocolTest`, `DefaultAgentLoopTest` (rejected actions, loop detection, whitelist,
  `fill_form`: all-or-nothing checks, stop on failure or page change, one decision, evidence per field; `pause`, the
  action gap and the 429 wait in virtual time; `upload_file` only from the test files folder; `find_element` and `read_page` on a long page; `wait_text` inside longer words and `exact`;
  which turns leave a screenshot),
  `PageSnapshotTest` (an open dialog first, what a long page keeps and counts as left out, the parts of a long text),
  `UploadFolderTest` (no path of the machine, no `..`, no link out of the folder, no hidden file),
  `FlowRunnerTest` and run-function tests with `FakeBrowserSession` and `ScriptedLlmClient`.
- `browser`: `PlaywrightBrowserSessionTest` (`exact` texts, rows only a script makes clickable).
- `verification`: `DefaultAssertionEvaluatorTest`, `RaceVerdictTest`.
- `core/domain`: clock tests with `FakeHarnessClock`.

## Open items

- Faza 9 adds a strict-schema variant for providers whose structured-output mode rejects optional properties; the
  in-code validation stays the judge (ADR-0008).
