# Testing with Pətək the right way

Read this before you write a scenario or a script around Pətək. It is for people and AI agents alike, and above all
for large passes (dozens of testers, hundreds of steps). `petek init` puts it in your project as `.petek/TESTING.md`
(Azerbaijani: `.petek/TESTING.az.md`).

The idea in one line: do not build queues, counters and step generators around Pətək. It already does that work, with
evidence and a correct exit code.

| Do not | Do |
|---|---|
| one step per tester | one step for all of them: `actor: "employee[*]"` |
| hand a failed `run` step to an AI | fix the flow; the failure is the finding |
| read the result with `grep`, or the exit code of a pipe | `petek`'s own exit code and `--json` |
| queue files and shell loops | one suite file |
| calendar dates such as `2026-12-06` | `{date.today}`, `{date.plus_7}`, `{date.minus_3}` |
| a scenario that needs yesterday's data | a scenario whose `setup` makes what it needs |
| `week-6b.yaml`, `week-6c.yaml` | one file, with its history in git |

The scenario format in full: [docs/PLAN.md](https://github.com/aslan564/Petek/blob/main/docs/PLAN.md) ("Ssenari
formatı"). A complete example:
[company-portal.yaml](https://github.com/aslan564/Petek/blob/main/docs/examples/company-portal.yaml).

## 1. Put independent work in one step

All actors of a step work at the same time; steps run one after another. A step per tester makes a queue of them.

```yaml
# Wrong: thirty steps, thirty turns
steps:
  - {id: leave_01, actor: "employee[n=1]", run: {function: request_leave, args: {from: "{date.plus_7}"}}}
  - {id: leave_02, actor: "employee[n=2]", run: {function: request_leave, args: {from: "{date.plus_7}"}}}

# Right: one step, everyone at once
steps:
  - {id: leave, actor: "employee[*]", run: {function: request_leave, args: {from: "{date.plus_7}"}}}
```

- Each tester's own sign-up, own request or own profile belongs in one step.
- Split steps only where one really needs the other: an employee asks before a manager approves.
- `parallel: true` is not for speed. It starts the actors at the same instant, which only a race test
  (`only_one_succeeds`) needs.
- For a site with request limits set `campaign.pacing` (`start_stagger_ms`, `max_parallel_actors`, `action_gap_ms`, which
  keeps one tester's requests apart in `do` and `run` steps alike);
  for a machine with too little memory, `campaign.wave_size`. `petek capacity` says how many testers it can carry.

## 2. `run` for what repeats, `do` only for judgement

In a `do` step an AI decides every action: slow, paid for, and different from run to run. Work that is the same every
time (open the form, fill it, save) is a brick: a flow of your own under `target_profile.flows`, run with
`run: {function: <name>, args: {...}}`.

- Name selectors under `target_profile.selectors` and use the names in flows. When a form changes, one line changes.
- Give `wait_for` and `expect_url` a `fail: {reason, message}`, so a missing field fails with a clear reason. Add
  `error: <selector>` where the site shows its error: the wait then ends about 2 s after a new error appears instead of
  running out. That place must show errors only: a "signed in, one moment" that stays there for 2 s ends the wait too.
- If the site's API is on another address (`https://api.example.com`), write it in full in `target_profile.api_prefix`.
  Otherwise its `429` and `500` answers are not counted; the report warns you and names the addresses.
- Never pass a failed `run` step to an AI to finish. Either the site changed or it is broken, and you want to know
  which. Fix the flow itself.
- To test that the site turns somebody away (a suspended company, a blocked account), use
  `run: {function: login, args: {expect: refused, message: "suspended"}}`. Code decides: it passes only on the site's own
  error holding `message`; always write it, for a mistyped password is refused as well. A time-out or a server error is
  not a refusal; a server error is reported as the site's defect. Do not count a failed `login` as success in a script. Your own `login` flow must name that error: `fail: {reason: login_failed, error: <selector>}`.
- Keep `do` for work whose path is not known beforehand, free exploration, and reading what a text means.

## 3. Take the result from Pətək's exit code

| Code | Meaning |
|---|---|
| 0 | passed |
| 1 | failed: a step or a check did not pass |
| 2 | did not start, or was stopped: configuration, refused target, aborted run |
| 3 | undecided: nothing failed, but some checks could not be judged |
| 4 | this machine could not carry it: too little memory or disk; that run tested nothing, the scenario is not at fault, and no other run failed |
| 130 | interrupted with Ctrl+C |

Read it right after `petek`. If the command ends in `grep` or `tee`, you get their code and a failed pass looks like 0.

```bash
petek --json run scenarios/week-1.yaml > week-1.json
rc=$?
echo "week-1 rc=$rc"
```

- Do not count by searching logs: the JSON holds the outcome and the passed and failed steps of every run. Logs stay
  on stderr.
- Two runs at the same time need a `PETEK_EVIDENCE_DIR` each. Afterwards `petek report <run|latest> --with <other folder>`
  writes both into one page, `joined/<run>/index.html`. For CI give both runs' `junit.xml`.
- `evidence/<run>/report/` has `index.html`, `summary.html`, `report.md`, `junit.xml` and `findings.sarif`.
- `petek --json findings <run|latest>` gives each finding with its step, request, answer and screenshot path.

## 4. Queue scenarios with a suite file

```yaml
suite:
  name: full-pass
scenarios:
  - week-0.yaml
  - {file: week-1.yaml, before_run: [["./reset-week-1.sh"]]}
  - week-2.yaml
```

```bash
petek run suite.yaml
```

- `petek plan suite.yaml` checks every file at once. `petek run` does so too before the first scenario starts.
- Scenarios run in the order written, into one report. An aborted run, or a scenario that cannot start, stops the suite;
  the earlier results stay. Go on with `petek run suite.yaml --from week-2.yaml`. Do not start from the beginning.
- `before_run` is a list of programs with their arguments, not a shell line, and works only for a local or private
  target. A non-zero exit code keeps the run from starting.
- One run at a time over one evidence folder. Do not start a second one on the same site: the testers would spoil each
  other's data and neither result could be trusted.

## 5. Every scenario makes the state it needs

- Build it in the scenario's own `setup`: the owner's sign-up, the company, the testers joining, the first data.
  Then any scenario can run alone, and one failure does not break all that follow.
- Call a reset script from `before_run`, not by hand.
- A password or role a scenario changes stays inside that scenario. Never copy account files over each other.

## 6. One scenario, one file

- Correct the file itself. For another number of testers use `petek run <file> --testers N`.
- Dates count from the day the run started: `{date.today}`, `{date.plus_7}` (in 7 days), `{date.minus_3}` (3 days
  ago), written as `2026-12-15` and fixed for the whole run. They work in `do`, in `run` arguments and in checks. A
  flow gets them as an argument: `args: {from: "{date.plus_7}"}`, then `{args.from}` in the flow.
- `{pass}` makes a text different in every pass and run, so an old one is not taken for the new one.
- In the step that exports something, check the file too: `download: {name_matches: "\\.xlsx$", min_bytes: 1000, within_s: 15}`.
  All three keys may be left out. The report names the files that came.
- `in_view: "Pay now"` or `in_view: "[id=pay]"` holds when a visitor sees it without scrolling and nothing covers it. A selector that
  starts with `#` needs quotes, because YAML reads the rest of the line as a comment. A text that is only inside a frame
  (`<iframe>`) cannot be judged: the check ends as undecided.
- `screen: 390x844` on a step gives it a window of that size, for example a phone's; the next step has the usual one again.
- `{url}` is a placeholder; to type the text itself write `{{url}}`. JSON needs no change.
- What is inside a frame (`<iframe>`: a payment form, an editor) is read, and `visible_text` finds its text. Testers click and type
  in it only when its host is the site's or in `allowed_hosts` of the target profile. `count` and the selectors of a flow do not
  look into frames.
- After a step that creates something, end its checks with `saved_once: {text: "... {pass}", within_s: 10}`: it fails when
  the thing was saved twice, or shown and gone after a reload. For each form add
  `run: {function: empty_form, args: {page: /order, submit: "#send"}}`: it fails when the site takes the form empty
  or with a wrong e-mail address or number, or a sign-up with two different passwords (it opens a few test accounts).
  For a sign-in add `run: {function: wrong_login, args: {page: /login, submit: "#in"}}`: it fails when somebody gets in
  with nothing typed or with a wrong password. For a button that saves a change add
  `run: {function: edit_form, args: {page: /orders, submit: "#save"}}`: it fails when the change is gone after a reload.
  The old value is put back afterwards; with `fields: numbers` only a number is ever changed, never a text;
  with `fields: own` only a record Pətək itself wrote is.
  For a search, a filter or a sorting add `run: {function: search_form, args: {page: /orders, submit: "#find"}}`:
  it fails when the list stays the same whatever is asked, or prices are in the wrong order.
  For a list or a table add `run: {function: list_checks, args: {page: /orders}}`: it sorts, filters, searches and pages the
  list and fails when the rows contradict what the page says (a wrong order, another status under a filter, a wrong counter
  or total, the same row on two pages, a filter lost after a reload). It changes nothing on the site and presses
  no link that deletes, archives or empties something. A row is opened only by its name or a "View" link; a page with a live
  connection is tried without it. With several lists on the
  page name yours: `list: "#orders"`; to try only some things: `checks: "sort,filter"` (also `counts`, `search`, `paging`, `state`).
  For a form that creates something add
  `run: {function: double_click, args: {page: /orders, submit: "#send"}}`: it fails when two quick presses save two. When the button
  stands in a list of equal entries and its entry has no field, the step cannot judge: there is no text to tell the objects by.
  For a shop add `run: {function: basket_checks, args: {page: /shop}}`: it fills the basket, checks its sums and quantities and
  empties it again, and never pays. For a form in several parts add
  `run: {function: form_parts, args: {page: /join, submit: "#next"}}`: it fails when going back loses what was typed. To test a
  form behind such a part write `page: "/join pass #next"`.
  To find buttons that do nothing add `run: {function: control_checks, args: {pages: "/,/orders"}}`: it presses the buttons of
  these pages in a copy of the browser that is thrown away, and changes nothing on the site. Those that may rightly do nothing
  just then (disabled, already chosen, "Reset", the button of an empty form) are not pressed; the step says how many. To see that the site shows a text as a text add
  `run: {function: markup_form, args: {page: /notes, submit: "#save"}}` (`list` as below): it types a harmless tag and fails when
  the site makes a part of its page of it. It saves a record like anybody who sends the form, up to three where the tag is turned down; the step says how many and how to find them.
  For a page with rules of its own (limits, fees, totals) write what must happen:
  `run: {function: form_trials, args: {page: /pay, submit: "#send", valid: "#amount = 100", trial_1: "refused | #amount = 9 | rule: Minimum 10", trial_2: "typed | #amount = 300 | shows: 306"}}`.
  A text in `shows` must be new: one the page showed before the form was filled in says nothing, and the summary says so.
  A value of blanks, or with blanks at its edges, stands in double quotes: `trial_1: 'refused | #name = "   "'`.
  Addresses and phone numbers of people outside the test team are never typed; the summary names the trials that were left out.
  To follow a new record from its form to its page, its list and its edit form write
  `run: {function: record_checks, args: {page: /items/new, submit: "#save", list: /items}}`. `list` may be left out when the form
  stands on the list or beside it. A form that writes to somebody (a message, an address to answer to) is not sent, nor one whose
  button says only "Send" when neither `list` nor the address (`/items/new`) tells that it makes a record: the step is skipped. The first record it makes is deleted again, to see that deleting works; the others stay on the site, and their names start with "Pətək".
  For a form that shows only after a button is pressed write `page: "/bills press #pay"`.
  A draft never sends a form that would write over somebody's text, the settings of the whole site or your testers' own
  sign-in data, and never cancels, ends or refunds anything it did not make. It approves, rejects or closes only what it made itself; if such a form is to be tested, write its step yourself on a site you can restore.
  When a step like this cannot tell what the site did, it is skipped, and the report names it among what was not checked.
- `direct_url` opens another tester's object. A record that the site itself lists for the other tester is public, so Pətək does not
  call it a hole: the report says that it could not judge whether it is kept from others.
- `page: "/>/events/*"` opens the first event `/` links to, when you do not know its address.
- A step about an object (`{event.order_created.id}`) is skipped as `creator_failed` when the step that creates the object
  failed: that one failure is the defect to look at.
- A defect of the site you already know about does not have to keep the run red. Write a note beside the one check that
  fails: `known_issue: {id: "BUG-12", reason: "A number shows instead of the name", until: "2027-01-31"}`. The run then
  passes "with 1 known issue", while any other error of that step still fails it. When the site is fixed the report asks
  you to remove the note; after `until` the check fails again. Keep a check without a note beside it that proves the page
  opened. An action (`do`, `run`) cannot carry a note: only a check can.
- `petek plan <file>` checks the file and shows who does what and the estimated AI cost, before anything runs. It also
  warns about an `upload` file that is not in `PETEK_UPLOADS_DIR`.

## 7. Measure speed and change too

- Every page a step opens is timed; the report's "Səhifə sürəti" lists them. Add a `site_health` step with `checks: perf`
  to time named pages on every screen size, and with `checks: look` to record how they look.
- `site_health` with `checks: mobile` also reports controls that lie over each other on a phone. `page_checks` has the check
  `privacy`: a password field that shows what is typed, the whole number of a card, a box for advertising ticked
  ahead. Its check `plural` tells "1 items" (English pages).
- Name the release (`petek run <file> --release v1.4.2`), then `petek compare <run|latest>` says what broke, what was
  fixed and what got slower. It exits with 1 when something got worse.
- `visible_text` and `not_visible` also find a part of a longer word ("Ad" in "Soyad"). Add `exact: true` when only the
  words themselves count, e.g. for the error message of one field.
- Live delivery is `wait_for` + `visible_text` + `latency_max`. Stability is `petek run <file> --repeat 3`.

## 8. Before and after a run

Before: read the `Warning:` lines (a misspelt `.env` name has no effect), then `petek doctor`
(environment), `petek capacity` (this machine), `petek plan <file>` (the scenario).

After:

1. Look at the exit code (section 3).
2. Read the three shelves of `summary.html`: to fix on the site, what Pətək could not do, what a person should look at.
   The second one is a gap of the test, not a defect of the site.
   - `bot_check`: the site's guard asked whether the visitor is a human. Pətək waits up to 20 seconds and never answers it.
     Nothing behind it was tested, so this is no bug of the site: ask for the test machine's IP address to be let through on stage.
   - A console error or failed request that stands on many pages is one finding: read its number of pages, then open one of
     the examples it names. The full list of pages is in the step's records.
   - If the connection of the test machine drops or changes, what failed meanwhile is not reported as a finding.
   - When a sign-in fails once and works at the second try, the report shows the first try as skipped. That is no bug of the site.
3. Evidence takes space. `petek storage` shows it, `petek clean --older-than 7 --yes` deletes old run folders, and
   `PETEK_KEEP_DAYS` / `PETEK_EVIDENCE_MAX_GB` do it after every `petek run`. For large passes keep
   `PETEK_EVIDENCE=failures` (the default since 0.7.0): one screenshot and page tree at the end of each `do` step, and for a failure the page tree and what the AI saw (`NNNN-prompt.txt`) of its last decisions.

## 9. A test without a scenario

`petek test --target https://your-site` explores the site, writes a scenario from what it found and runs it.

- Without `--testers` it takes 6 testers, or fewer when this computer's memory carries fewer; the first line says how many. A
  number you write yourself is refused at once (exit code 4) when it is too high: write a smaller one, or add `--over-capacity`.
- `--max-pages N` is the number of different pages the explorer reads in the whole test, for the visitor, all roles and the time
  of the run together. Give a deep address (`--target https://your-site/shop`) to have that part read first.
- The draft names what it left out and why ("Left out, it deletes or closes something for good: ..."). If such a form may be
  sent on your test site, write the step by hand.
- If the summary says it is not known which pages `robots.txt` closes, open `/robots.txt` of your site: it must answer 200 or
  404. Then explore again; until then only the first page is read.
