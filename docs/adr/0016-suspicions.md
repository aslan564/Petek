# ADR-0016: The AI proposes a suspicion, code confirms it

**Status:** Accepted
**Date:** 2026-12-30
**Deciders:** Aslan (owner)

## Context
Without a scenario Pətək finds what its checks were written for. A person finds more, because they try something, see that the
page does not fit it and look closer. The model can do that part, but rule 2 of `AGENTS.md` says that code decides what is a
fault, and a testing tool that reports what a model believes reports faults that are not there.

## Decision
- **The model may only say where to look.** A tester in a `suspicions` step has the usual tools and `suspect`. Its suspicion is a
  `Claim` with a `Relation` of a closed set that code can look up on the page by itself. A new kind of suspicion is a code change.
- **Code repeats the tester's own actions from a page opened anew**, waits until the page stands still, and answers wrong, right or
  "cannot tell". Wrong twice with the same reading is a finding, `unexpected_result`, for a person to look at. Everything else
  the model says or concludes, a `report_problem` or `done(success=false)` included, is no finding.
- **The page says what a choice means, not the model.** The value of a claim is one the tester typed or chose, whole, and still in
  force; for `rows_obey` the control the value was chosen with names the column, exactly it ("Payment status" is not "Status",
  "Search customers" says what the list holds, not where it looks), and the comparison ("at least", "is not"; `ClaimWords`). A page that never said it is not judged. Whether "min" leaves out the very value is never guessed.
- **Every other reason goes first.** Numbers with units, days near midnight, cut texts, more pages, tax beside a total, results
  drawn elsewhere, a row whose value could not be chosen itself (it may belong to the one chosen), words a search takes apart,
  what a search finds by other forms or names of a word (typed text is held to a column only where the page says "contains"), a choice in a column whose values may take one another in (only final states such as
  "Failed", and countries, owners and the like are known not to, `RowClaims.FLAT` and `FINAL`: "Warning" may mean "and worse", "Open" "in progress" too), a range typed backwards, a total or a count that was there before the choice, a total beside other numbers in the rows (hours, quantities) or of
  visitors who came twice, a count over several kinds, a second tick in the same filter (out of sight too), a choice not applied yet, a category or a type that holds others, rows that come by a
  connection that is held back, fields the browser fills in again on the way back: none of them is a finding. `finds` also needs a part of the
  text to find the row, which shows that the search looks there at all.
- **It only looks.** Writing requests are held back in the browser as for `list_checks`, and a claim whose replay wanted to send one
  is not judged. No hold stops a plain link, so a page whose address may do something (`/tasks/5/complete`, `?do=…`,
  `ListActs.asksForDeed`) is not even asked for on any host of the site, in a frame neither. A redirect the server answers with is
  followed by the browser before anybody is asked, and an address whose words nobody knows as a deed is opened. When the hold is lost (a service worker), the step ends and
  keeps what was confirmed. Trying records Pətək made itself is left for later.
- **One loop.** `DefaultAgentLoop` runs it with its guards, limits and evidence; the step brings a `SuspicionDesk`.

## Alternatives
- **Let the model report and ask it a second time:** the same model is wrong twice in the same way, and rule 2 forbids it.
- **Only repeat what changed on the page and report every difference:** measured on a real application, 6 of 9 differences that
  showed every time were no fault (a slow load, a time that moves).
- **Give the `do` step of every scenario the tool:** a written task says what must happen, and exploring would lead it away.

## Consequences
- A suspicion costs AI answers and a few page loads; a step has a time limit and takes no time from other checks.
- What a relation means still comes from the model ("this filter means at least"), so a finding asks for a person's look.
- A filter that does nothing at all, and leaves no trace in the address, is not told apart from one that still has to be applied.
- What code cannot tell for sure is lost: a filter whose controls do not say what they do is never a finding.
- A button that changes something by a GET request of a script, and says nothing of it in its name, is still pressed, as in
  `list_checks`; `docs/TECH_DEBT.md` names it.
- What code cannot read (a chart, a list without headings) stays "cannot tell"; reading more is work for `list-facts.js`.
