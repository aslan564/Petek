# Code review: what every change passes before it is ready

A green build proves that the code compiles, that the rules a machine can check hold and that the tests somebody
thought of pass. It does not prove that the right thing was built or that nothing was forgotten. This page is the
second half of the gate. It applies to people and to AI coding agents alike; `AGENTS.md` makes it mandatory.

## Order

Code is reviewed **before it is pushed**, and pushed before it is merged (the owner's rule, 2026-12-30).

| # | Stage | Passes when |
|---|---|---|
| 1 | Write the change and its tests, commit locally | `./gradlew spotlessApply build` ends with exit code 0 |
| 2 | **Three reviews**, separate from each other (below) | all three are handed in |
| 3 | **Findings**: prove, fix, look again | no open `blocker` or `major` finding |
| 4 | **The gate** on the final commit: `scripts/gate.sh check` (build, lint, unit, architecture, launcher and end-to-end tests; needs Node 18 or newer) and `scripts/gate.sh review <file>` | both say so |
| 5 | Push, open the pull request with the review record, draft → ready | the push is accepted |
| 6 | Merge | the owner does it |

If stage 4 or a comment on the pull request leads to another change, that change starts at stage 1 again; only what it
changed is reviewed again. The tests are remembered for the content, the review for the commit: after a rebase or a new
commit message that left the content alone, `scripts/gate.sh review <file>` is enough.

**The hook.** `.githooks/pre-push` refuses a push of code whose content did not pass stage 4. `./gradlew build` copies it
into the clone's git directory (on Windows run `sh scripts/install-hooks.sh` in Git Bash) and leaves a hook of your own
alone: call ours from it. Every commit of the push counts, also a file that came and went again. Skipping the hook
(`--no-verify`) takes the owner's word for that push. The hook believes the record it is given: it stops forgetting, not
lying.

**Documentation.** A change of `*.md` files alone needs one reader and no gate, also on top of commits that passed.
Markdown the product ships or tests read is code: everything under a `src/` directory, `README.md`, `README.az.md`,
`launcher/README.md`, `docs/PLAN.md`, `docs/TESTER_GUIDE*.md` and `docs/TARGET_CONTRACT.md`.

## Three reviewers

The reviewers are three separate people or agents. None of them wrote the change, and none sees the others' findings
or the author's opinion of the code before handing in their own: a reviewer who is told that something is fine tends to agree.
Each one gets the commit range, this page, `AGENTS.md` and the requirement documents the change touches, and reads the
surrounding code, not only the changed lines. Reviewers change no file.

A fourth role, the **lead**, is whoever answers for the change: hands out the reviews, joins findings that are the same,
settles the severity, checks the fixes and writes the record. While a serious finding is open the lead lets nothing pass.

### A. Architecture and design (the architect)

- Does each piece live in the right feature and layer (`docs/ARCHITECTURE.md`, `docs/adr/`)? Konsist sees imports; it
  does not see a rule of the domain written in an adapter, or a port that leaks its implementation.
- Is the same rule written twice (Kotlin and page script, explorer and runner, two features)? Will they drift apart?
- Does a class do one thing? Files that are already large must not grow without a reason.
- Is there a simpler design with the same behaviour? Is anything unused, or general without a second user?
- Do the thirteen rules of `AGENTS.md` hold, above all: code judges and not the model, no verdict without evidence, no
  site-specific behaviour?
- If the panel or a report changed: texts, states (loading, empty, error), keyboard use, contrast, consistency.
- Do the documents still say what the code does?

### B. Correctness and tests (the senior developer)

- What input, order or timing makes this wrong? Null, empty, very long, non-ASCII, duplicates, zero and one, a late or
  missing answer, a retry, two testers at once.
- Coroutines: is cancellation passed on, is blocking work off the caller's dispatcher, does a Playwright object stay
  on its own thread, is everything opened also closed on failure?
- **False verdicts** are the worst defect of a testing tool. Can this report a fault that is not there, or call a
  broken page passed? Can "could not judge" turn into "passed"?
- Would the new tests fail if the change were taken out? Is there a branch no test reaches?
- Did an existing format, option or default change for somebody who upgrades?

### C. Security and target safety (the security reviewer)

- Secrets: can one reach a log, a prompt, evidence, a report or a command line (`SecretCanaryTest`)?
- Can Pətək write to, delete from or leave the target where it must not (ownership, production hosts, `is_test`,
  redirects, records it did not create)?
- Page content and AI answers are untrusted: injection into prompts, HTML, YAML, SQL, shell, file paths; patterns and
  recursion a hostile page can blow up.
- The panel: local only, `Host`/`Origin`, token on every request, escaping.
- Files: permissions, path traversal, symlinks. Network: SSRF, redirects, time limits, size limits.
- Dependencies: when `gradle/libs.versions.toml` changed, and before each release, run
  `python3 scripts/check-dependencies.py`: it fails when a shipped library has a known vulnerability.

## A finding

Each finding names the file and line, the input or sequence that triggers it, what happens and what should happen, a
severity, and whether it was **reproduced** or only **read**.

| Severity | Meaning | What happens |
|---|---|---|
| `blocker` | Data loss, a leaked secret, a write where none is allowed, a false verdict on a common page | fixed before the pull request is ready |
| `major` | Wrong in a case a user will meet | fixed before the pull request is ready |
| `minor` | Wrong in a rare case, or a design that will cost later | fixed, or written into `docs/TECH_DEBT.md` |

A matter of taste that no rule covers is not a finding.

The author does not have to agree with a finding, but has to answer it:

1. **Prove it.** Write the test that fails because of it. If no test can be made to fail, the finding is closed as not
   confirmed, with the reason.
2. **Fix it** in the same commit as its test.
3. **Look again.** The reviewer who found it reads the fix.

If fixing means changing the architecture or a rule, the owner decides first.

## The record

`scripts/gate.sh template` prints an empty record: one line per reviewer (the range that was read and how many findings)
and a table with finding, severity, reviewer (A, B or C) and outcome (fixed in which commit, not confirmed and why, or
moved to `docs/TECH_DEBT.md`; `open` while it is not answered). The same text goes into the pull request. "No findings"
is written out too. `scripts/gate.sh review` refuses a record with a reviewer missing or not run, an unknown severity, or
a finding whose outcome is not `fixed in <commit>` or `not confirmed: <why>` (for a minor one also `moved to docs/TECH_DEBT.md`).

## What a new version must not make worse

`ReleaseGuardEndToEndTest` (part of `e2eTest`, so of the gate) runs `petek test` without a scenario on a small site of
our own whose records belong to everybody. It fails when anything others wrote there is changed afterwards, when a
planted defect found before is missed, and when a correct site gets a new false alarm. It fails on better results too:
raise `FOUND` or shorten `FALSE_ALARMS` in the same commit. Never lower them to get a green build; that is the owner's
decision. The scores on real sites are measured separately before a release.

## Lessons

A serious mistake that got past a review is written here with what would have caught it. If it has a shape a machine can
see, it becomes a rule in `CodeRulesTest` instead of one more thing to remember.

| Missed | What catches it now |
|---|---|
| 0.12.0: `\b` and `\W` next to Azerbaijani or Cyrillic letters: "Загрузка документов" counted as a page still loading | `CodeRulesTest` |
| 0.12.0: a form behind a button skipped the "deletes for good" check, because that check hung on data only ordinary forms have | C: follow every new way to reach a write back to each existing refusal |
| 0.12.0: a product name with a number in it was read as the price, so a correct shop failed | B: try each new verdict on ten *correct* pages with awkward names, numbers and languages |
| 0.12.0: a run without a scenario renamed the site it tested and left it so | `ReleaseGuardEndToEndTest` |
| 0.12.0: a changed value stayed on the site when the step failed before putting it back | C: what is put back is put back in `finally`, or the result names it |
| 0.12.0: the same protocol copied into a second class lost one of its conditions | A: a copied rule is a finding |
| 0.12.0: a request timeout that ended with the headers, while the body could take for ever | B: every read from outside has a limit on size and on the whole time |
| Until 0.12.0: a library brought in by another one had known vulnerabilities | `scripts/check-dependencies.py` |
