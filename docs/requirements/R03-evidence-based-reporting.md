# R03 — Evidence-based reporting: ids everywhere, three-source judge, stability

**Status:** Implemented · **Plan:** Faza 5 · **ADRs:** 0005, 0007

## Requirement

No verdict without evidence: every step is recorded, every pass/fail is tied to at least one screenshot, DOM read,
network exchange or oracle answer. Everything has an id (`run_id`, `agent_id`, `step_id`, `event_id`,
`correlation_id`). Findings show what the sender did (A), what the receiver saw (B) and what the target's test API
says (C). Repeating a run measures stability and flags flaky steps.

## Why

A developer must be able to act on a report without re-running anything, and to trust that a "failed" is the target's
fault, not the tool's. Evidence is also the product's sales material (Faza 12).

## Architecture

- **Store.** `features/evidence` writes runs, identities, steps, events, receipts, artifacts, assertions, findings and
  usage to one SQLite database (single writer, WAL) plus artifact files; `core/sqlite` owns the connection.
- **Ids.** `core/domain` generates UUIDv7-based ids with prefixes (`run_`, `scn_`, …); agent ids are `a01…` without an
  upper bound (rule 4). `workspace_id` joins them in Faza 8 (ADR-0011).
- **Failure evidence (0.7.0).** The action a step failed at keeps its screenshot and its accessibility tree: the
  sub-action a `run:` flow stopped at (`RunTrace.captureScreenshot`) and the page the orchestrator photographs when an
  agent crashed or got stuck (`HarnessEvidence.screenshot`). A finding that names no evidence of its own (an agent's
  failure) is shown with what its step left (`BuildFindingBundlesUseCase`), and `petek findings` prints the step, what
  the agent reported and every evidence path, not only the finding's key.
- **Evidence on disk (0.7.0).** `PETEK_EVIDENCE` (`EvidenceLevel`, default `failures`) sets what a step keeps; step
  screenshots are JPEG (page looks stay PNG); `share.html` embeds only the pictures of what went wrong (`--share-full`
  for all). `features/evidence` `Retention` plans which run folders the limits (`PETEK_KEEP_DAYS`, `PETEK_KEEP_RUNS`,
  `PETEK_EVIDENCE_MAX_GB`, `PETEK_KEEP_FAILED_DAYS`) let go, never a running, kept (`petek keep`, `.petek-keep`) or
  baseline run; `FileSystemEvidenceFolders` measures and deletes them (folders only, records stay); `petek storage` and
  `petek clean` (a dry run without `--yes`) use the same plan, and `petek run` applies the configured limits after the
  runs. `DiskGuard` stops a run whose estimated evidence does not fit on the disk (exit code 4; `--over-capacity` allows it) and
  `NearlyFullDisk` drops a running test to the minimum under 1 GB free.
- **Judge.** `features/reporting` `ThreeSourceJudge` folds A/B/C into `FindingRecord`s classified `BACKEND`,
  `DELIVERY_UI`, `SITE_CHECK`, `INVESTIGATE`, `FLAKY`, `AGENT_FAILURE` or `INCONCLUSIVE`. A check whose evidence
  cannot decide it (`Verdict.INCONCLUSIVE`, Faza 24.12: a race nobody attempted or with one racer, unreadable racer
  requests, `stale_text`, a latency known only as a range around its limit, a check whose object no event carried,
  `id_unavailable`) is no evidence for A, B or C; a step whose
  only non-passing checks are such gets one `INCONCLUSIVE` finding on the "tool gap" shelf, never one about the site,
  and the run is not PASSED (the summaries count them as "inconclusive", JUnit as a property, SARIF as a note). A step that failed with a key becomes a
  finding of its own (when a check of the same step and tester failed too, that check's finding carries the tester's words in its note and there is one finding, except for a problem of the environment, such as `bot_check`): a site defect a deterministic check saw (`error_page` when the step ended on a page the site answered with an error, `unhealthy_page` from `site_health`, or from a `login` with `expect: refused` that met a server error,
  `wrong_text` from a brick's `read` (INVESTIGATE), `access_not_refused` from `direct_url`, `empty_form_accepted` and `wrong_email_accepted` from `empty_form`, `wrong_number_accepted`, `left_unchanged` and `password_mismatch_accepted` from `empty_form`, `wrong_login_accepted` from `wrong_login`, `rule_broken` and `unexpected_result` (INVESTIGATE) from `form_trials` and `suspicions` (only what code saw wrong twice, never what the model said), `list_checks` and `record_checks`, `unexpected_result` also from `empty_form`, `record_wrong` from `record_checks`, `search_ignored`, `filter_ignored` and `wrong_sorting` from `search_form`, `edit_lost` from `edit_form` and `record_checks`, `saved_twice` from `double_click`, `basket_wrong` from `basket_checks`, `parts_wrong` from `form_parts`, `forbidden_accepted` when the site accepted the request a forbidden-action
  step's `http_status` expects it to refuse, sent by the tester's own page during the action) is `SITE_CHECK` with
  UI/network evidence, a finding about the site told in the check's own words, never a tool gap (when the step's record has no
  room for every problem, all of them stand in a `LOG` file among its evidence, and a finding that quotes an error of the page's
  own program says what that means for a reader: `ScriptErrors`); so is a race several
  racers won by the site's own answers (`several_winners`, 2026-09-30), while a race nobody contested is
  `INCONCLUSIVE` (`uncontested`); the summary also names what the run's scenario left unchecked (its `coverage:` lines,
  recorded at the run's start: roles the explorer never saw, ideas it could not write and why; 2026-09-30) and the `run`
  steps that could not judge (`StepRecord.judged`, 2026-12-30), so a passed
  run is never read as "everything was checked"; the report prints as a PDF when asked for (`report.pdf`: the
  panel's PDF button and `index.html`'s "PDF yüklə", `petek report --pdf`), from `share.html` by Chromium's own print
  (`ExportReportPdfUseCase`, `PlaywrightPdfPrinter`; 2026-09-30); finished runs of several evidence stores are told in one page
  (`petek report <run> --with <folder>[@<run_id>]`, `JoinReportsUseCase`, `joined/<run>/`; 2026-12-30): nothing is judged again and
  the other stores are only read; a run is compared with an earlier run or release of
  its scenario (`petek compare`, the panel's Müqayisə, MCP `compare_runs`; `compare-<baseline run>.html` and `.md`, one pair per file): only what the
  site did is a change, a step a lost tester left undecided is not comparable, and speed is compared only where the
  site sets it (`RunComparer`, 2026-10-01): real-time delivery, the deterministic `run` steps and the pages' own timing
  (every page a tester opened and `site_health`'s `perf`, which the report's "Səhifə sürəti" shows per page and screen; a
  change of screen without a load is an estimate, shown apart as "Ekran keçidləri" and never counted as worse); how the pages look is
  compared too (ADR-0014, 2026-10-01): a look's frames are evidence (`VISUAL` artifacts and a `page_look` row,
  taken by code), the overlay and crops under `report/visual/<baseline>/` are derived from them, `visual.json` names
  every input by artifact id and verified sha256, and a changed look counts as worse only with the owner's
  `--visual fail` gate; a finding without
  evidence of its own links its step's last screenshot, which `site_health`
  takes on the first page that went wrong; the plain summary names a problem several testers saw once, with how
  many saw it (2026-09-27). A finding whose step has no check of the sender's own shows as A what the sender did,
  from its own record (`do: <task> -> PASSED: <summary>`), never a blank; that record only shows, the checks alone
  classify. A FAILED check of any source keeps the actor's page next to its own evidence (the target's answer, the
  request), and a FAILED group check (a race) keeps every racer's page, so each failure has a screenshot
  (`RecordingVerifyStepUseCase`, `ContractDemoEndToEndTest`).
- **Expected outcomes.** `ExpectedOutcomes` is the one place that decides which failing-looking records the test
  expected: a lost race (`lost_race`) and an expected refusal (`permission_denied`), each together with the agent's
  own records of that action (same correlation id); and a recovered turn, one tool call of an action whose own record
  (`do: …`, `run …`) PASSED, such as a `select` whose error listed the options the agent then chose from, or a retried
  attempt of a run function, so findings, the summary and stability never count a step the action completed as failed. Which step is a permission test is decided by code in the
  orchestrator from the step's assertions (`not_visible`, `http_status` 401/403, ADR-0007), never from the wording
  of the agent's report; the report shows such rows as "icazə verilmədi" and counts them as passed. The requests the
  tester's page sent during such an action are read too: one the site accepted on the method and path of such an
  `http_status` is `forbidden_accepted`, whatever the agent said (Faza 24.2). That `SITE_CHECK` finding takes in the
  tester's other failing checks of the step (the control it must not have seen, a probe the site then refuses as
  already done) with their screenshots, instead of a second `INVESTIGATE` finding about the same defect (2026-12-07).
- **Report.** `BuildReportUseCase` → `ReportModel` → `HtmlReportWriter` / `MarkdownReportWriter`: summary, steps with
  screenshots, assertions, latency stats (avg/p95/max per receiver), findings with A/B/C, failed agents, stability,
  usage (tokens, cost per agent). Reports live next to the evidence (`<runDir>/report/`).
- **Stability.** `run --repeat N` groups runs; the stability analysis reports pass rate and flaky steps. Each run
  that did not pass a step is put on whom it failed on (Faza 24.13, `FailureKeys.causeOf`): the site (a failed check,
  a defect code saw, no e-mail sent, a racer's request turned down), the surroundings (inbox, shared IP, AI provider,
  browser, a wave that could not check it) or the tester's agent (a loop, the step limit, a time-out, and what follows
  from it); an actor whose own action broke leaves its failed checks moot. Only a step the site fails at times is
  `flaky`; one that varies because of agents, surroundings or runs that did not check it is "qeyri-sabit ... (saytın
  xətası deyil)" (`unsteady`), in the report and the panel.
- **Roll call (2026-10-01).** Every report sets the run's planned testers (`roster`) against who acted and lists every
  tester × step without a result of its own (`not_reached`, and the runner's `skip` of a tester out since an earlier
  failure, with why), every step nobody ran (`uncovered`, and a wave plan's FAILED `coverage` gap, failed rows) and an
  early stop (`abort`); "every agent completed its steps" is printed only when the roll call was closed (`roll_call`)
  and nobody is missing; a run without a closed roll call (killed, still going, or older) says so instead. A run over
  the machine's advised capacity says so next to its timings (`capacity`); the customer summary says how many testers
  did not get to all their steps, how many steps nobody ran and why the run stopped early. In JUnit the uncovered step
  and a `never_reached` row are failures; `run_aborted`, `wave_not_started` and `failed_earlier` rows of `not_reached`
  are skipped cases. JUnit has one case per tester and step: the step's own record and the agent's actions inside it
  are one case, judged by the step's own record (by the actions when there is none), so one failed step is one failure
  and a step that recovered from a failed action is a passed case with that action in its `system-out`; the "Səbəb"
  tally counts the same way. A `never_reached` record is no
  finding against the tester.

- A `db` check keeps `NNNN-db.json` (artifact type `DB`): the statement with `?` for each bound value, the values by
  name (a secret-looking name as `***`), the expectation, how many times it asked, the columns and rows read (password,
  token, secret, hash, otp, salt and api-key columns as `***`; text evidence also passes `SensitiveText`), the verdict
  and every difference. A finding of a failed `db` check links it. A `db_checks` entry is a harness step record
  `db_check:<name>` (action `db_check`, no agent): a row of the step table (`StepTable.isDbCheck`) and so its own JUnit
  case; PASSED, FAILED, or SKIPPED when the database could not answer (counted as inconclusive). The HTML and Markdown
  reports list these rows again in their own section, «Baza yoxlamaları», after the step table. A failed check of the
  target's own data with no sender beside it (a `db_checks` entry, a check-only step) is a BACKEND finding whose note
  says the data is not what the check expected, not that it contradicts a sender (`ThreeSourceJudge.NOTE_TARGET_ONLY`).

- A check that fails as its scenario's `known_issue` note says (`{id, reason, until}`, `KnownIssue`) is recorded
  `KNOWN_ISSUE` with the same evidence as a failure and the note itself (`AssertionRecord.knownIssue`). It is no finding
  and does not fail the run; the reports list every note in «Bilinən fərqlər» with what became of it
  (`KnownIssueState`: still shows, fixed so the note can go, failed because the note expired or the check could not look).
  In `petek compare` a step whose only difference is known is `KNOWN_ISSUE`, never a regression or a fix; when its note
  expires it is `STILL_FAILING`, and any other failure of that step is `NEW_FAILURE`.

## Modules and key types

`evidence`: `EvidenceRecorder`, `EvidenceQuery`, `RunRepository`, `ArtifactStore`, `FindingRecord`, `UsageRecord`.
`reporting`: `Judge`, `ThreeSourceJudge`, `ReportModel`, `ReportWriter`, `StabilityAnalysis`. `orchestration`:
`RunFinalizer`, `FinalizeRunUseCase`. `app`: `UsageFlushingFinalizer`.

## Verification

- `evidence`: SQLite store tests (unique constraints, single writer), `InMemoryEvidence` fixture for others.
- `reporting`: judge classification tests, report writer tests (HTML sections, Markdown), stability tests.
- `app`: `ReportCommandTest`, `UsageFlushingFinalizerTest`.

## Open items

- The report's "steps passed" counts every recorded action (each agent turn and flow sub-action: 315 for a 10-tester
  demo run), the CLI summary counts the orchestrator's tasks (33). Both are correct and both are called steps; one
  name for each, and the table grouped by task, when the panel and the report are reworked (Faza 12). The panel's run
  list and its test's end note already count as the report does (one definition, `StepTable`), so a run failed only by
  a step nobody ran shows that failed step there too.
- Evidence tiers (`ORACLE_CONFIRMED`, `UI_NETWORK`, `LLM_JUDGED`) on every finding — Faza 10 (ADR-0010).
- Single-file HTML with inline screenshots and PDF export for sharing — Faza 12.
- Regression baselines between releases — Faza 14.
