# ADR-0004: Whitelisted agent actions, deterministic `run` steps, harness-held secrets

**Status:** Accepted
**Date:** 2026-09-25
**Deciders:** Aslan (owner)

## Context
LLM agents are non-deterministic and can drift from the task. Registration of 29 testers is repetitive and must be
fast and stable. Test credentials and one-time codes must not be sent to an external model.

## Decision
- An agent may only perform the actions of the sealed `AgentAction` type: navigate, click, type, select, fill_form,
  upload_file, read_text, wait_text, pause, get_email_code, get_phone_code, done, report_problem. The model sees a numbered element
  snapshot, never raw HTML.
- `fill_form` (added 2026-12-07, owner's decision): a slow AI (a command-line AI may take minutes per answer) made
  every form cost one answer per field. `fill_form` fills up to ten fields of one form and clicks an optional submit
  element in one answer. It adds no new browser capability: every field is checked as its own `type` would be (ref on
  the page, placeholders, the test team's contacts) before any runs, is typed or, on a `<select>`, chosen in, and is
  recorded as its own step with a screenshot; the first failure or a page that moves to another address stops the
  rest. It counts as one decision of the step budget.
- `pause` (added 2026-12-07): a long test on a real site spent almost half its time on pauses made by waiting for a
  text that never comes, each one recorded as a failed step and three of them on one page taken for a loop. `pause`
  (1-60 s, default 5) only waits: a passed step, and not a loop. The harness also paces on its own:
  `campaign.pacing.action_gap_ms` keeps a tester's actions that can send a request (navigate, click, type with Enter)
  that far apart, and when the site answered `429 Too Many Requests` during an action the tester waits 5 s, doubling
  up to 60 s while the 429s go on, before its next decision, and the model reads why.
- `upload_file(ref, file)` (added 2026-12-07): testers could not attach a file to a form at all. The model names a
  file of the test files folder (`PETEK_UPLOADS_DIR`), never a path: `UploadFolder` refuses an absolute path, a `..`
  or a link that leaves the folder and anything unreadable, and the refusal lists the folder's files. So neither the
  model nor a campaign can send the site a file of the machine (a key, a database). A flow's `upload: {selector, file}`
  step goes through the same folder.
- Deterministic flows are `run` functions in code (`register_owner`, `register_and_login` for invitation or company
  code, `seed_company`, `login`, `verify_identity`, `read_email_code`). `do` is used only where judgement is being
  tested (e.g. the admin's UI sign-up, creating an announcement).
- Secrets and codes stay in the harness. The model types placeholders (`{self.password}`, `{vars.email_code}`) and
  the harness substitutes them before typing.
- Loop detection (3 identical actions), step limits, invalid-decision limits and timeouts end a task with a typed
  `FailureReason`.

## Options Considered

### Option A: Free-form browser agent (the model gets full Playwright/HTML access)
| Dimension | Assessment |
|---|---|
| Complexity | Low |
| Cost | High tokens (full HTML) |
| Scalability | Poor reproducibility |
| Team familiarity | Medium |

**Pros:** flexible. **Cons:** unbounded actions, secrets exposed, flaky, expensive.

### Option B: Everything scripted (no LLM)
| Dimension | Assessment |
|---|---|
| Complexity | Low |
| Cost | Zero tokens |
| Scalability | High |
| Team familiarity | High |

**Pros:** deterministic. **Cons:** tests nothing a scripted E2E suite would not already test, and cannot explore new UI.

### Option C (chosen): Whitelist + `run`/`do` split + placeholders
| Dimension | Assessment |
|---|---|
| Complexity | Medium |
| Cost | Tokens only where thinking is needed |
| Scalability | Good |
| Team familiarity | High |

**Pros:** bounded, auditable actions and reproducible setup. Passwords never reach the LLM.
**Cons:** new capabilities need code changes, by design. The `run` flows depend on the target's `data-testid` contract.

## Consequences
- Easier: reasoning about what an agent can do; evidence per action.
- Harder: `run` flows break if the target's markup diverges from docs/TARGET_CONTRACT.md (selectors are overridable per campaign).
- Revisit: the explorer phase (Faza 6) may need more tools. Add them as new `AgentAction` subtypes.

## Action Items
1. [x] Protocol, loop, run functions, placeholders.
2. [ ] Add `get_phone_code` (integration fixes, in progress).
3. [x] A real site's markup: aligned with docs/TARGET_CONTRACT.md, or selectors and flows overridden in the campaign
   (`target_profile`, Faza 10).
