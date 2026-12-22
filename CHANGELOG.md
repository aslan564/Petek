# Changelog

What changed between releases, newest first. A release that changes a default, a file or a text people read says so
under **Changes you will notice** first. Releases before 0.7.0 are described in their GitHub release notes.

## 0.8.0 (2026-12-22)

The answer to the testers' report on 0.7.0 (P9–P11), and database checks.

### Changes you will notice

- **A button is named by its own text, not by its `title`** (P9). Names follow W3C accname as Chromium computes it:
  `aria-labelledby`, `aria-label`, the label, the element's own text, then `title` and `placeholder` (a field with
  both is named by its `title`, as in Chromium). A `title` or `aria-describedby` that is not the name now shows as
  `[28] button "Sync" (description: "Pull plans from the store")`, and `find_element` finds it. The page text the AI
  reads is `Page format: 3`.
- **An option whose label starts with a capital "İ" is found** (P10). JavaScript lowercases "İ" to "i" plus a
  combining dot, so "işə qəbul" never matched "İşə Qəbul". `select` now also compares labels with case and accents
  folded, and takes the one option that holds the text as a word start ("auditor" for "Auditor (observer)") or as a
  piece spanning words (a label whose first letter was lost). A piece that fits more than one option is not guessed:
  the error lists them, as before. `wait_text` had the same fault: "icazələr" now finds "İcazələr".
- **Left-out elements say where they are** (P11). A long page's gap reads `… 9 elements omitted here (under
  "Leave")`, naming up to 3 headings, so the AI knows what to ask `find_element` for. Page text cut short ends with
  `… (text cut: 4000 of 9000 characters shown; wait_text looks at the whole page)`.

### New

- **Database checks.** A step's `assert` can hold `db: {source, query, params, expect: {rows, equals, matches},
  within_s}`: a read-only query against one of your own databases (`source: employee` reads `PETEK_SQL_URL_EMPLOYEE`,
  no source `PETEK_SQL_URL`), with `:name` parameters bound to templates such as `{self.email}`, and asked again once
  a second while `within_s` allows (a write that arrives through a queue). `db_checks:` are made once at the end of the
  run, each its own step row and JUnit test case. Every check keeps `NNNN-db.json` with secret-looking columns as `***`.
  The PostgreSQL JDBC driver now ships with Pətək; queries run in a read-only transaction that is rolled back, within
  5 s and 100 rows, only on loopback or private hosts. The older `sql` check is unchanged. The
  HTML and Markdown reports show `db_checks` in their own «Baza yoxlamaları» section, and a failed one says the data
  is not what the check expected instead of speaking of a sender that does not exist.

### Tests

- `petek --json compare` is a published format too: its shape is in `app/src/test/resources/golden/compare.shape.json`,
  built from a comparison with every part filled in (steps, deliveries, pages, looks). The text and JSON of
  `compare` moved to `CompareOutput` and are tested directly; the output did not change.
- Every MCP tool is called once as meant and once with a mistake (`McpToolsTest`): an unknown id, an answered
  question, a write in a read-only session and an unexpected failure each give a readable tool error.
- `RunLockTest` reads the other process's answer from its stdout only, so it no longer fails where
  `JAVA_TOOL_OPTIONS` is set (the JVM writes "Picked up …" to stderr).

## 0.7.1 (2026-12-21)

### Changes you will notice

- **JUnit XML has one test case per tester and step.** The step's own record and each agent action inside it used to be
  separate cases, so one failed step counted as two failures. A case now fails when any of its actions failed, and
  its time is the step's.
- **A blank tab is shown to the AI at once.** The agent loop gave an empty page up to 4 s to draw before every
  decision, also on `about:blank`, where a tester's browser starts and nothing is ever drawn.
- **A page that goes on through several documents no longer breaks a step.** Reading the page retried once after a
  navigation; a page that lands on another page that forwards at once lost that race. It is now tried up to 4 times.
- **0.7.1 has no mac-arm64 bundle.** GitHub had no macOS runner free twice in a row, so the release was run with the
  new `without_mac` switch of `release.yml`. On Apple silicon use `petek-0.7.1-any-jdk25.zip` (needs JDK 25) or 0.7.0;
  `npx @aslanovaslan/petek@0.7.1` on a Mac stops with a download error that links the releases page.

### Tests

- Three tests check a rule across every output at once: no link secret in any file, the database or command output
  (`SecretCanaryTest`); every failed step keeps its screenshot, accessibility tree and, for an AI step, its prompt
  (`FailedStepEvidenceTest`); the shapes of `--json findings`, JUnit XML and SARIF stay as published
  (`PublishedFormatsTest`, golden files in `app/src/test/resources/golden/`).

## 0.7.0 (2026-12-21)

The answer to the testers' report on 0.6.0 (P1–P4, P6–P8) and to evidence filling the disk.

### Changes you will notice

- **Less evidence by default.** `PETEK_EVIDENCE` (new) decides what a step keeps: `minimal`, `failures` (default),
  `standard` (what 0.6.0 kept: a screenshot after every action) or `full`. With `failures` a passed step keeps its last screenshot only; a failed one
  keeps its screenshots, accessibility tree and the prompts of its last 3 decisions. Set `PETEK_EVIDENCE=standard`
  for 0.6.0's amount.
- **`PETEK_SCREENSHOTS` is deprecated.** An env file that sets it alone still works as before (it means `standard`
  plus its screenshot rule) and the run warns once. When both are set, `PETEK_EVIDENCE` wins.
- **Screenshots are JPEG** (`NNNN-screenshot.jpg`, quality 75), several times smaller than PNG. Page looks
  (`expect_look`) stay PNG, because they are compared pixel by pixel. Older runs' PNG files are still shown.
- **`share.html` embeds only the screenshots of failed steps and findings**; the others are listed by name.
  `petek report <run> --share-full` writes `share-full.html` with every screenshot.
- **Link tokens are masked** (`***`) in steps, findings, text evidence, every report and the log: the values of secret
  link parameters (`token`, `code`, `signature`, …, also percent-encoded inside a sign-in redirect's `next=`), JWTs and
  long random path segments. Screenshots are not changed.
- **The prompt names its page format.** Each decision's user turn has a `Page format: 2` line before `Current page:`.
  The prompt is not an interface for other programs (the MCP tools are) and may change in any release; when the page
  text changes visibly the number goes up and this file says so. Format 2 is 0.6.0's: an open dialog comes first,
  under its own heading (0.6.0 changed that without a word; the testers' P6).
- **A run refuses to start when its evidence will not fit** on the disk (`--over-capacity` or
  `PETEK_OVER_CAPACITY=true` lets it start). When the disk is nearly full (under 1 GB free) during a run, steps fall
  back to `minimal` with one warning instead of filling it.
- **A failed action keeps its accessibility tree** next to its screenshot (the testers' P8).

### New

- `petek --version` and `petek version` print the version, and with the npm launcher its version and the bundle's
  SHA-256 (the testers' P1).
- `PETEK_IGNORE_KEYS` quiets the "unknown setting" warning for one's own names, with globs (`PETEK_OWN_*`; the
  testers' P2).
- `petek findings` prints each finding's step, what the agent said or what was seen, and its evidence files, and a
  finding without its own files shows its step's (the testers' P3).
- Evidence limits, all off by default: `PETEK_KEEP_DAYS`, `PETEK_KEEP_RUNS`, `PETEK_KEEP_FAILED_DAYS` and
  `PETEK_EVIDENCE_MAX_GB`. They are applied after every run. A running run, a kept run and each campaign's newest
  finished run are never deleted. `petek run` applies them (runs started from the panel or MCP do not yet; `petek clean` does it any time).
- `petek storage` shows how much space each run's evidence takes and what the limits would delete. `petek clean`
  deletes old runs (a dry run unless `--yes`), and `petek keep <run>` protects one (`--undo` lets it go).
- After a run without limits, Pətək warns when the evidence passes 10 GB or the disk has under 2 GB free.
