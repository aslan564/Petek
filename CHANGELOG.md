# Changelog

What changed between releases, newest first. A release that changes a default, a file or a text people read says so
under **Changes you will notice** first. Releases before 0.7.0 are described in their GitHub release notes.

## 0.12.3 (not released yet)

### Changes you will notice

- **A drafted scenario ends with up to three `suspicions` steps.** Each asks your AI for up to `max_steps_per_agent` answers and
  works for at most seven minutes, in time of its own on top of the others. Delete the steps when you want neither.

### Finds more

- **The AI says what looks wrong, code decides whether it is.** `run: {function: suspicions, args: {page: /orders}}` lets a
  tester use the page's filters, searches and choices on its own. When something looks wrong it hands in a suspicion of a kind
  code can look up: a choice that stays after going back or is lost by a reload, rows that do not fit the choice, a search that
  does not find a row by its own text, a count or a total that is not the rows', a server error. Code makes the same actions
  again on the page opened anew, twice; only what is wrong both times is in the report. Nothing is saved, sent or deleted.
- **A label of which three letters or fewer are left before its dots is told.** "Sid…" for "Sidebar items" on a phone was taken for
  a text cut off with a sign.
- **A site without a server that takes the empty form just like the filled one is told.** Until now both saying "Quote ready" was
  "could not judge". "Issued" and "granted" are words of success, too.
- **A form gets values its fields take.** The example in the field decides where its name says nothing ("NNNN-NNNN", "e.g. 95",
  "6-digit code", "+1 (555) 000-0000"), every next day of a form is a later one (a stay ends after it began), a birthday lies in the
  past, a child is five and "Minutes" asks for a number.
- **A text the site calls too short is sent again as long as the site asks** before the form is judged.
- **Two forms of one part of a page, told apart by a heading, each get their own fields** in the check steps as well, not only in
  the explorer. A coupon is sent by the button beside it, not by "Checkout".
- **`list_checks` types what people type and takes changes back.** It searches a row by its whole name, types a least and a
  most into the fields of a range (also the wrong way round, and with a comma between the thousands) and holds the rows to
  them, and looks whether Back and an emptied search bring the first rows back.
- **`record_checks` tells a cancelled text that comes back.** What was typed into the edit form and cancelled must not stand
  there again when the form is opened anew.
- **`list_checks` goes on to another list.** `instead` names pages whose lists are tried when the list of `page` cannot be judged;
  a draft fills it by itself.

### Easier to read

- **All problems of a check are in a file on its step** when the text of the finding cannot hold them.
- **Cut-off texts of one page and screen are one problem** with "and N more", so counts of problems fall without a loss.
- **A finding that quotes a script error says what that means** for whoever reads it.

### Fewer false alarms

- **A field for a number, a code or a coupon is not expected to show a text of the tester's** ("the text was not seen").
- **"Previous" sends no form.** A guide with a box to tick was opened as a form.
- **A picture the tester's own proxy keeps away is advice, not a broken picture.** One of the site itself is still told, and so is
  one on a host nobody knows when the tester has no proxy.
- **The account, telephone or code a field shows as its example is not typed itself**, only made-up digits in its form. A personal
  number still is: it carries a check digit. The explorer keeps only the form of an
  example, but for one that is all the name its field has.
- **A site without a viewport tag is told once for the missing tag.** A phone shows its pages shrunk, so "61 px wider" and "texts lie
  over each other", true only in a narrow window, are not told of it.
- **A site that asks for thousands of things at once no longer ends the run.** While what a page writes was held back, each of its
  requests took a part of the browser thread's stack, and a large application ran out of it (`StackOverflowError`). The stack is
  larger now, and a page that is still too deep for it fails that tester's actions alone.
- **A step that could not be judged tells the other testers of nothing it made.**
- **A form or button something lies over is "not evaluated"**, not an error of the browser.
- **A page that stops answering for 150 seconds gets a new browser** instead of holding up the tester; what the old one had sent is
  "not known", not "nothing was sent".
- **A check whose page is closed to testers is "not evaluated"** instead of failed; signing in there still fails.

## 0.12.2 (2026-12-30)

Without a scenario Pətək now goes to the part of the site you name, opens the pages behind its cards and buttons, and checks
baskets, forms in several parts, lists and its own records much further.

### Changes you will notice

- **`page_checks` without `checks` tries three more things:** `access`, `formats` and `repeats`. A site that passed before may
  now fail on a button without a name. For the old set name the checks yourself:
  `checks: anchors,images,alt,meta,leaks,totals,plural,counts,order,objects,next,outbound,mirrors,lists`.
- **`site_health` looks at narrower phones too.** `mobile` now also opens the page 320 px wide, and it tells cut-off texts and
  menus that open outside the screen.
- **`record_checks` deletes the first record it made itself.** The others stay on the site, as before.
- **A drafted scenario also shops, up to the payment, and goes through forms in parts.** These two checks never press "Buy
  now", pay, order or send the last part of a form that does. As before, a draft does try the site's own payment form when it
  has one: keep the test site's payments in test mode.
- **An address in "do not touch /invoices" is left alone by the explorer, the trial touch and the drafts,** however the sentence is
  put, in any of the four languages; in doubt it counts as forbidden. A page or a form that leads or writes there is left out
  too, and the notes of the exploration name what was left alone. Until now it only was no address to begin with.
- **The checks after a written flow that stopped where the browser could not go on are "not evaluated".** Until now they ran on
  the page of the step before and could blame the site for it. The step itself still fails.
- **`goto` to the `#` address the page already stands on loads the page anew.**
- **`page_checks` tells a picture that does not load once,** not again on every page that shows it.
- **More changes are held back while Pətək only looks.** Where it presses a button to see what opens, a GraphQL change behind a
  fragment, and a saved filter whose value looks like a GraphQL question, were taken for questions and reached the site.

### Finds more

- **A room or a table is reserved again without a scenario.** 0.12.1 took "Reserve now" for a button that changes the room.
- **The part of the site you name is the part that is tested.** Addresses and telling words of your instructions decide what is
  crawled, which forms and lists are tried and which steps a drafted scenario holds. A sentence that says what to leave alone
  no longer draws the tester there. When you give addresses, the first round of the crawl reads only pages under them, for every
  tester; the records and lists of an administration page are worked with only when you gave its address.
- **`list_checks` asks what people ask of a list.** A search, a filter or a sorting that makes the list forget another one,
  `%` or `_` taken for "anything", going back to an earlier search where the page still writes the newer word into the field,
  a blank page past the last one, and sortings behind a menu, a link or a heading.
- **`record_checks` follows its own records further.** A text taken out that comes back, a fraction silently changed, a long
  name that breaks the list on a phone, a tablet or a desktop, a refusal that empties the form or shows the program's own
  words, a sorted list that forgets its order after an edit or a deletion, and a deleted record that is still there. It deletes
  only the first record it made itself, by the button in that record's own row. Forms that take one word only (a tag, a
  branch) are filled in too. Blanks are tried in every text that names the record, a long name of many words in the list as
  well as one long word, and where a name can never be changed another text of the record is. An edit form is opened from the
  record's own row or by the address of its pencil, never from somebody else's row.
- **A rule kept in the settings is a record too.** Where you give the address of a part of the settings that keeps a list of
  its own (`/settings/tags`), its empty form is filled in and followed like any other. A form that shows what is set already,
  and the parts about access, keys and people, are left alone as before.
- **A phone and a tablet show more.** `site_health` tells texts that lie over each other or are cut off without a sign,
  and menus and dialogs that open outside the screen; the words of a side menu folded to nothing are left out. A button painted
  over the end of a heading is told as well. The same problem in every row of a list is told once.
- **More lists are read:** one with a single row, a table without headings that holds one link in every row, and a grid drawn
  on a canvas that keeps its rows as a table for screen readers.
- **A list is worked once it has something in it.** Where a drafted scenario fills in the form of a list, the list is worked
  after that, not while it is still empty. A choice in a menu (an author, an assignee) or of a label in a row is kept or
  forgotten like any other, and a search has to find an accented word in either case. What every link of a page carries along
  (`?state=open&sort=recent`) is no choice, so tabs beside a sorting are tried as the filters they are.
- **The way back from a choice.** After "Assigned to you", the list's own "All" has to show every row again. An empty list is
  still asked whether a search or a tab forgets the choices made before it, and a record without a name is not taken for a
  sorting that went wrong.
- **`record_checks` tries what a site forgets to expect:** a name with a bracket nobody closed, which must not break the site,
  and the same name twice, where the second must not take the place of the first without a word. "1 comments" is told on a
  new record's own page and where a search finds one row, not only on the pages of `page_checks`.
- **An edit has to keep the rules a new record has.** On two more records of its own `record_checks` tries the name of another
  record, which must not push that one off the site, and a name of blanks; an edit that is refused must keep what was typed.
- **A field whose id is made up at every drawing is found again.** Ids like `:r3:` or a UUID are no longer written down; the
  field is found by its name, its label or its place.
- **Pages told apart by a deed in the address are pages of their own** (`/wiki?action=new`). A feed (RSS) is no longer judged
  as a page.
- **Forms are filled in as a person does.** A sign-in button that stays disabled is not waited for, a box with a drawn one over
  it is ticked with the keyboard, and the search of a list of choices and the fields of a part that is switched off are left
  alone.
- **Pages behind buttons and cards are found.** A product card, "Checkout" or "Next" that opens a page without being a link is
  followed like one, while nothing that writes is let out. A form in several parts is filled in to learn the part behind it, and
  that part's form is tested too (`page: "/join pass #next"`).
- **`basket_checks` shops as a visitor does,** up to but never including the payment: what was added is there with its price,
  the sums, the tax and the delivery are right, `+`, `−`, odd quantities, sold-out things, unknown codes and a reload do what
  they should. It leaves the basket empty and never touches one that held something before.
- **`form_parts` goes back and forth in a form of several parts:** what was typed must still be there, and the last part must
  show each value under its own name and never the password.
- **`page_checks` listens like a screen reader and reads numbers.** `access`: fields and buttons without a name, things only a
  mouse can reach, texts too faint to read. `formats`: `8506.788016184606`, `2026-01-05T10:00Z`, one price in two ways. `totals`
  reads a summary with tax, discount and delivery as well.
- **Back works where a site draws its pages itself.** The browser's back button is judged by the page's own history, so a page
  drawn without loading is gone back from like any other.
- **A page with a frame that never arrives no longer stops a tester for good.** A map or a video further down that the browser
  loads only when somebody scrolls there, or one whose server is silent, kept `list_checks` waiting for ever in 0.12.1.
- **Addresses that begin with a sign are read whole:** `/-/admin/users`, `/~sam`, `/@sam`. The first was read as
  `/admin/users`, so neither "test" nor "do not touch" met the page.
- **A note that stays in its field may be cleared.** `empty_form` no longer calls it a defect that a form of one field takes an
  empty note, when the field still holds the note once it is saved. A note that leaves its field, as one added to a list does,
  still has to say something.
- **`empty_form` tries more wrong values:** a name of spaces, letters for a telephone number or a post code, half a person, an
  address cut off at its `@`. **`double_click` watches the balance:** an amount taken twice is told although no list shows it.
- **`page_checks` finds a sentence written twice,** one right under the other (`repeats`), and tells the same missing heading
  or description once, with its pages.
- **A tester stays signed in.** `empty_form` and `form_trials` no longer send a sign-up form as a tester who is signed in; on
  some sites that ended the session, and every later step met the sign-in page.
- **`edit_form` puts a title back whose change moved the page.** Where the address is made of the title (a wiki), the form is
  opened again at its new address, or by the "Edit" of the page the site led to; until now the changed title stayed.
- **A form is sent although a list of choices stayed open over its button:** the list is closed with Escape first. Until now
  such a step ended as a browser error.
- **The report says what the page limit kept closed.** When the limit is reached, the panel names how many pages were found and
  not opened. "Previous result" and "Next page" are no longer taken for the button that sends the search above them.

## 0.12.1 (2026-12-30)

Pətək now works a site's lists and follows a new record from its form to its page, tells a problem once instead of on
every page, and raises fewer false alarms. A test also says before it explores when this machine cannot carry it.

### Changes you will notice

**What a drafted scenario does**

- **Drafts work the site's lists.** One `list_checks` step (see Added) for each page with a list, a table or a button that
  sorts, at most 8, before the steps that write.
- **Drafts follow a new record.** One `record_checks` step (see Added) for each kind of record, at most five. The records
  stay on the site, with their "Pətək" mark.
- **A draft may run up to 90 minutes.** Checks of lists and records get time of their own (5 and 4 minutes each) and take
  none from the other steps. What does not fit is left out and named in the draft.
- **A draft names the forms it leaves out.** Forms that write over something, close or delete something for good, cannot
  be told apart, or are past the limit of eight are listed with the reason in the draft and in the run's report.
- **Closing a period or a year is never pressed.** "Close period", "dövrü bağla", "закрыть период" and "dönemi kapat"
  count as irreversible, like deleting.
- **A draft cancels nothing and decides about nothing it did not make.** "Cancel subscription", "Siparişi iptal et", "Abunəliyi
  dayandır", "Отменить запись", "Refund" and a plain "Cancel" are pressed by no step. Approving, rejecting, assigning and "Close ticket" are done only to
  an object the draft itself created. The draft names what it left out.
- **`record_checks` keeps off forms that pay, order, invite or write to somebody**, by the address, the button and the fields: a
  contact form gets none, wherever it stands, and neither does one that asks for an e-mail, a phone or a user name, books a place or
  joins something. A button that only says "Send" or "Submit" needs a list of such things, or an address
  such as `/items/new`, before a record is made with it. The draft and the run follow the same rule; the draft names what it left out.
- **A button on the page of one thing is pressed only when it adds, sends or answers something.** "Suspend", "Mark as paid",
  "Check out" and "Add to blacklist" are left to scenarios you write yourself.
- **A form with several buttons is sent by its main one**: "Publish", not "Save draft" or "Create tag only".
- **A draft leaves no webhook behind.** Forms that connect the site to another service are not sent by a draft or the trial
  touch: once saved, such a connection sends the site's data out long after the run. Write the step by hand if it may.
- **A draft changes only what the run itself wrote.** `edit_form` raised a number on older records and put it back; a run
  stopped in between left it changed. Drafts now use `fields: own`: a field is changed only when its row, card or form
  shows a text of Pətək's or the tester's own address. `fields: numbers` still works in your own scenarios.

**Starting a test**

- **`petek test` checks the machine before it explores.** Without `--testers` it takes 6 testers, or as many as the memory
  carries, and says so. A number you wrote that is too high is refused at once with exit code 4, unless you add the new
  `--over-capacity` (or `PETEK_OVER_CAPACITY=true`). With `--json` the answer has `machineLimit: true`. The panel's "Test et" and the MCP tool `test_site` check it too.
- **A run your machine cannot carry has an exit code of its own, 4.** Too little memory, or no room on the disk for the
  evidence, ended with 2, the code of a mistake in the scenario. `petek run` and a suite now end with 4, and so does
  `petek test`, before the exploration or when the memory is found short only as its run starts. A failure still wins: when another run of the same
  command failed, the code is 1. If your script treats 2 as "stopped", add 4. In `petek --json run` every run has
  `abortReason` (null when it was not stopped), and the text output says `Stopped: ...`.
- **`--max-pages N` holds for the whole test.** Each pass (the visitor, every role, the explorer during the run) had N
  pages of its own. N is now the number of different pages read in all. The visitor takes at most half when roles follow,
  and with a target such as `/shop` the pages under it come first. An
  existing command with the option reads fewer pages than before: raise N to keep its reach. Without the option nothing changes.
- **When nobody can tell what `robots.txt` closes, less is done.** A file that moved is followed, up to five redirects. A
  server error or no answer used to count as "nothing is closed". Now the explorer reads the first page only and says why,
  and a full test of a site open for testing does not start.
- **A site open for testing gets ten testers at once, however the waves are cut.** Testers who stay for every wave were
  not counted, so a few more could be there.

**What the report says**

- **One message of the browser is one finding.** The same console error or failed request on many pages, met by many
  testers, was a finding on each. It is told once, with the number of pages and testers and the first pages as examples.
  The number of findings can be lower than before on the same site.
- **A passed step that ended on a refused page says so.** A page answered with `403` or another `4xx` that shows a text
  is no failure by itself, and the report did not show it. The step's `page_errors` line now names the method, address and
  status and becomes a finding to look into. A step that expects a refusal, or names the code, gets no such line.
- **"Could not judge" is no pass anywhere.** The step said skipped while the runner's record beside it said passed and was
  counted. It is now a value of its own in the evidence, so the number of passed steps can be lower than before.
- **One slow page no longer takes a tester out.** A page that did not answer in time is opened once more. A sign-in of the
  setup that failed is tried once more when the other testers are through; if that works, the first try is no finding and
  its checks count only after the second try. When the first three testers fail again in the same way, nobody else tries. A
  function that only checks the site never excludes its tester from the rest of the run. The step itself still fails.

**What a tester sees**

- **Sites in English, Azerbaijani, Russian and Turkish are read alike.** "Çıkış yap", "Hesabı kapat" and "Выход" are
  buttons no draft may press, "Не удалось сохранить" and "Başarısız" a refusal, "Yadda saxlandı" means done. Capitals of
  Azerbaijani and Turkish (`ŞİFRƏ`) are the same words. "Unsuccessful" and "uğursuz" no longer pass for a success. The
  explorer follows no link that accepts something or cancels an order or a subscription.
- **What is inside a frame is read.** Fields, buttons and text of a payment form, a map or an editor in an `<iframe>` are
  listed under the frame's name. Testers use them when the frame is the site's own; one of another site is only read, until
  its host is in `allowed_hosts` of the target profile or in `PETEK_ALLOWED_HOSTS`. `read_page`, `wait_text`,
  `visible_text` and `not_visible: {text}` look there too, but no latency is measured there. The explorer, the ready
  checks and selectors (`count`, flows) still look at the page itself only.
- **More of what can be pressed is listed.** The `summary` of a part that opens, a button without a box of its own
  (`display: contents`), one far down the page that is not drawn yet, and up to 3000 elements of a page instead of 1000.

### Added

- **`list_checks` works with a list as a tester does.** `run: {function: list_checks, args: {page: /orders}}` sorts,
  filters, searches, turns the pages, reloads, opens a row and goes back. Code compares what the page says with its rows:
  their order, the value chosen, the counters, "Showing 1-20 of 57", a row on two pages, a choice that is lost. The browser
  lets out no request that could change something, opens no WebSocket and presses no link or button that reads like a deed
  ("Delete", "Empty trash", `?archive=1`). It opens a row only by its own name or a "View" link, and sends a filter only by its
  own button. A page with a live connection is judged without that connection. A difference must show twice; a list that changes on its own is not
  judged. What the page's own words contradict is `rule_broken`. A search that misses a shown row is `unexpected_result`,
  and only when other words of the row do not find it either.
- **`record_checks` follows a new record through the site.** It makes a record with a form and compares its page, the list
  and its edit form with what was typed. The name holds `%`, `/`, `#`, `&`, quotes, `<b>`, an emoji and Azerbaijani
  letters, so lost text and dead links are found. It then edits the record, leaves the form unsaved, presses Escape in a
  dialog, and tries blanks, 300 characters, a number below zero, an end before its start and a name that must be unique
  twice. The new failure key is `record_wrong`. A note about one change ("Describe this change") need not be kept, a
  field an editor hides is skipped, and "Voucher name" is taken as the record's name.
- **A step can check a downloaded file.** `download: {name_matches: "\\.xlsx$", min_bytes: 1000, within_s: 15}` passes when
  the page gave the tester such a file since the step's `do` or `run` began, also one made by a script or opened in a new
  tab. All three keys may be left out. A file that never finishes is given up after 120 s; it used to hold the tester for ever.
- **`in_view` checks what a visitor really sees.** `in_view: "Pay now"` or `in_view: "[id=pay]"` holds when it is wholly in
  the window without scrolling and nothing covers it. A text that is only inside a frame is not judged.
- **A step can run in a window of its own size.** `screen: 390x844` sets the browser window for that step only.
- **Two evidence folders, one report.** `petek report <run|latest> --with <folder>` (several times if needed,
  `<folder>@<run_id>` for a certain run) writes `joined/<run>/index.html` and `report.md` in your evidence folder: the runs
  next to each other, every finding once with the runs that saw it, each step's result in each run. The other folder is
  only read.
- **A bot check is recognised.** A page such as "Verify you are human" gets up to 20 seconds to pass by itself and is
  never answered. One that stays ends the step as `bot_check`, a problem of the test set-up, never a finding of the site.
  The checks of that step are not evaluated, and the explorer does not learn the page.
- **`page_checks` finds a wrong plural.** The new check `plural`, on unless you name your own `checks`, reports a counter
  such as "1 items" on English pages.
- **`site_health` finds controls that lie over each other on a phone.** The check `mobile` also reports a button, link or
  field covered by another one. Layers, menus, sticky parts and anything that moves are not judged.
- **`{{name}}` types `{name}` itself**, so a literal `{url}` can go into a field. Braces that hold no name (JSON,
  `{{7*7}}`) stay as written. The SQL of `db` checks has no such escape.
- **For contributors:** code is reviewed before it is pushed (`docs/CODE_REVIEW.md`, `scripts/gate.sh`), and a test that
  hangs fails with the stacks of all threads after 5 minutes (15 for end-to-end, 60 for scale and live runs).

### Fixed

**Runs**

- Every run with more than 100 testers ended with "telemetry tags carry machine words only", also with telemetry off, and
  hid the real reason. Nothing was sent anywhere. The group in the local file is now `101-up`, and a run that cannot be
  counted goes on.
- A page no longer stands still while a tester pauses. When Pətək stands between the browser and the site (closed pages of
  `robots.txt`, blocked production hosts, held writes), a button pressed right before a pause could seem to do nothing.
- "Sent 12.50" is a sum and means that the form was taken; it was read as a time of day.
- A trial that types an address at `example.com` is made again: such an address belongs to nobody.
- "Place Order" is tried before the second of many "Add" buttons, and a step says which "Add" it means.
- An answer full of comments or tags that never close no longer holds a run for many seconds while it is looked at for a bot
  check.
- Jackson 2.21.7 closes known vulnerabilities of the version another library brought in.
- An answer from outside that never ends (`robots.txt`, the ownership file, the reachability check) is cut off in time.
- What broke because the tester's own network was away or changed (`ERR_NETWORK_CHANGED`) is no finding of the site.
- A tester kept off closed pages stays so after its browser was restored, a reload and going back. The explorer's read-only
  view refuses key presses and signing out, and every browser call counts as a sign of life.

**Signing in**

- "The login page shows no form" on a site with an old session open: the session is cleared and the sign-in goes on. An open
  session counts as the tester's own only when the page shows its name or e-mail as the signed-in user.
- A form of the site with a password in it (a database, a mail server) no longer signs the tester out. A tester signed out
  to try a sign-up form signs in again afterwards.
- `wrong_login`: a sign-in button that stays disabled is the site refusing. It used to end in `browser_error` and leave
  the tester signed out.
- `site_health`: a page that leads a signed-out tester to the sign-in page is not judged as itself.

**Checks of forms**

- `form_trials` recognises a valid form that was taken without a request or a word that it is done: by the next step, a
  result or a new row. A bad value that leaves the same trace was taken.
- `form_trials`: a `shows` text that stood on the page before proves nothing. `hides` compares numbers like `shows` does.
  Blanks reach the form as written, in double quotes.
- `form_trials` types no e-mail address or phone number of anybody outside the test team; such trials are left out and named.
- `record_checks` said that a site did not take the form when it was sent where the browser's watch does not reach, or led to a
  page whose own words read like a refusal. A record found in the list is kept, whatever the requests say.
- `record_checks`: "Registration deadline" beside "Start date" is no end of a period. An end before its start is `rule_broken`
  only when the page says so, and "Names do not have to be unique" is no rule that they must.
- `record_checks` left a form alone as one that "writes to somebody" when it had a line like "Write a note about this page
  update". Beside other fields such a line is a part of the record. A form with a commit message is still left alone.
- When a run has no time for every list, the draft keeps the most telling ones. A list the draft itself fills was left out first.
- `record_checks`: the very same form sent twice, where the site leads to the first record again, is one record and nothing lost.
- "Nothing was saved" and "Not yet completed" are no success, in four languages.
- `edit_form` with `fields: own` took any row with the word "Pətək" (a honeycomb) for a test's own. It asks for a run's code now.
- When a text that a step was to save does not show and the page sent nothing, the note says so, and names the field for which
  the browser held the form back.
- `double_click` in a list of equal entries ("Add to cart" on every card) typed into the page's search field and then waited
  for a button that was gone. It also no longer counts rows of a page nobody looked at before.
- Labels such as "Yaşayış ünvanı" or "Essay title" are no longer taken for an age or a count. "ИНН" is known as a personal
  number, and so are Turkish labels of counts and prices.
- Choosing an option moves the focus to the list first, as a visitor does.

**Checks of pages**

- A number in a product's name is no longer read as part of its price ("Phone 15 900 AZN"). A price that can be read in two
  ways and a range are not judged. Prices in roubles are read.
- "Rating: high to low" is no longer held to the prices, "Least expensive first" rises, and more names of price sortings
  are known in Turkish, Azerbaijani and Russian.
- `direct_url`: a record the site itself offers to the second tester is not private, and a bot check's `403` is no refusal.
  Neither is judged.
- `page_checks`: one entry, next page or language version that cannot be opened no longer loses the whole result.
- A problem `site_health` found is no longer listed a second time as a tester that failed.
- `find_element`, `read_text`, `click_if_visible` and `if_visible` wait for a page that is not drawn yet before they say
  that something is not there.
- Words a page in Azerbaijani shows in capitals by style ("INİTİALİZE", "QIZIL") are found as they were written.

**The explorer**

- Several forms without `<form>` in one part of the page, and equally named fields of several cards or rows, are told apart.
  A form nothing tells apart is left out with a note. A button below a whole list no longer sends the search field above it.
- `robots.txt`: a file that begins with a byte order mark lost its first group, and a path in other letters (`/кабинет`) did not
  cover its escaped form, or the reverse.
- `record_checks` in a draft went to one file editor in many places and missed the form with a list of its own. Such a form is
  taken once now, and an app whose forms all have the address `/` gets a check for each.
- "Order now", "My orders" and "Resort map" no longer make a page a list. A very long dotted line no longer breaks the reading
  of a page.
- A page that works only with its query (`/product?item=1`) is opened with one it was linked by, never with a secret in it.
- What breaks at an address the explorer guessed and no page links to is not reported.
- "Loading products…" is waited for, now also in Spanish, German and French (a menu entry "Laden" is a shop, not that), and a route after the `#` is read once the page
  before it is gone. A page that never came is named and not learned.
- Buttons that only change the language are not pressed, buttons called by a sign alone ("⇅") are when they are known to
  change something, and a "Save" button is not taken for one that only shows.
- A form one role finds behind a button is tried by that role, with the rules another role's page showed.
- A drafted step that presses a button without a text field no longer looks for a text that can never show. A draft moved to
  the site's first page takes your own paths and `goto` steps along.

**Reports**

- When a tester reports a problem in words and a check of the same step fails too, the finding starts with the tester's words.
- Every message of the browser has a fingerprint of its own in the SARIF file, whatever the order they were met in. A tool
  that remembers findings by fingerprint sees those of earlier releases as new once.
- A tester whose first check of a step met only messages of the browser no longer hides a problem its second check found.
- A refused preflight (`OPTIONS ... -> 429`) was sometimes missing from the failed requests on a busy machine.

## 0.12.0 (2026-12-29)

Pages built in the browser are read once they are there, a run without a scenario checks what a form, a filter and a list
really do, and defects of a list and a double click are found.

### Changes you will notice

- **A site made for testing is tested in full without an ownership proof.** Pətək used to only read practice and demo
  sites, since nobody but their owner can publish the proof. It now runs everything there when the site carries
  `/.well-known/petek-open-testing.txt` with the line `petek-open-testing=yes`, or is on Pətək's reviewed list. At most 10
  testers are there at once, `PETEK_PROXIES` is not used, and pages the site's `robots.txt` or the list closes are
  not used. The report names the site as not yours. Every other site needs the proof as before.
- **The report shows what the explorer saw.** `petek test` and the panel's one-button test add the section
  "Kəşfiyyatçının gördükləri": dead links, pages too wide for a phone and the like, one line per thing with its first
  pages. Nobody checked them a second time, so they count nowhere. The number of findings now also says how many are the
  site's, how many a person should look at, and how many are Pətək's own (a tester that could not go on).
- **Your own sign-in flow is used by a run without a scenario.** When the site's target profile names a file with your
  `login` flow, the draft kept waiting for the sign-in of Pətək's own contract and no signed-in step ran. The draft now
  carries your flows and selectors. A file that cannot be loaded stops the test with the reason; it used to go on with
  guessed forms. A site that never shows who is signed in is fine too: write `target_profile: {names_user: false}`.
- **A site address with a path works.** With a target like `https://site.example/shop` the sign-in page `/login` was
  looked for under `/shop`. A link that is only a question (`?page=2`) opened the folder instead of the page and was
  reported as dead.
- **A page that arranges itself for the phone by script is not "too wide" any more.** It was measured at the moment the
  screen became small. A page that sticks out is now measured again for up to 0.8 s.
- **A page that says "Loading…" is waited for.** It used to be read as it stood when it asked nothing of the site at that
  moment, so the explorer learned empty pages and the AI needed one more decision after each opened page. The wait is at
  most 4 s, and a tester does it once on a page that always says so.
- **The part of the site you name comes first.** With a target like `/shop` the explorer spent most of its pages on the
  rest of the site. On a page without `<form>`, buttons such as "↑", "+" or another language's name are not taken for the
  button that sends the fields.
- **A draft leaves alone what cannot be undone.** Forms and buttons that delete or close an account, a place or a
  project ("Confirm Deletion") are not pressed by a drafted scenario.
- **Forms are filled in as a person would.** Phone, personal number and income fields, and a password in a plain text
  field, get a value of their kind; the field's name and example are read when it has no label. A message that appears
  after sending and names no error counts as accepted. An empty sign-in form is tried without an account too. A settings
  or webhook form with a secret field is no longer taken for a sign-up.
- **`saved_once` does not ask a page to keep what it has no place for.** A calculator that shows its answer and keeps
  nothing failed with "gone after a reload". Forms without a free text field get no such check in a draft.
- **A run without a scenario tries the page's own rules.** The AI is now asked once more about each page with a form (at most
  ten pages): what does the page say must hold, and which values would show a mistake? "Minimum 10", "fee 2 %" or "balance: 1000"
  become the arguments of the new run function `form_trials`: a step that sends 9 and expects a refusal, sends 10 and expects it to
  be taken, or types 300 and looks for 306. The AI never sees the result: code types, sends and compares. A form that
  breaks words found on the page is the site's defect (`rule_broken`); a number the AI calculated, or a rule only it
  thought of, is something a person should look at (`unexpected_result`). You can write such steps by hand too. It
  costs one more AI call per page with a form; nothing is asked where only reading is allowed.
- **Forms behind a button are found.** "Pay" in a row of bills or "New ticket" opens a form no test had seen. The explorer presses
  such buttons (at most four a page, sixteen a site) while the browser lets nothing out that could change the site, learns the form
  and tries it through its button; the run functions take `page: "/bills press #pay"`. Buttons that delete, decide or sign out are
  never pressed, nor is any on a page with a WebSocket or a service worker, where writing could not be stopped.
  A page that sends very long GraphQL queries, or has a tag of thousands of characters, is read like any other.
- **A draft writes over nothing that was there before the run.** The normal use of an edit form renamed a page somebody had
  written and saved the settings of a whole site. Forms that open with somebody's text in them, forms of a site-wide settings page
  and forms that change the password, user name or e-mail address of the account in use are sent by no step of a draft now; the
  draft says which and why, and the owner may write such a step by hand. Nor does a draft delete, approve, reject or assign
  something it did not create: whether a role may do so is told from the page, where the button must not be shown. Boxes that
  pick the rows of a list are no fields of a form, and a button with no name at all is pressed by no step.
- **A late answer is waited for.** A form that answers after a second or two, silently or with "Processing…", was read too early.
- **A page closed to testers does not stop the test.** On a site open for testing the explorer learned closed pages as well,
  and the first step that went there stopped its tester. They are left out now, and a check of many pages goes on
  with the next one.
- **A drafted run gets time by its size.** Every draft had 20 minutes, so a big site's run was cut off in the middle; now it is
  two minutes a step, from 20 up to 60.
- **A request the browser called off is no failure.** Opening another page cancels what the last one was still asking for
  (`net::ERR_ABORTED`); it was reported as a failed request of the site.
- **Every problem the AI notices is kept.** Only the first one of a page was; the same mistake in a menu is told once.
- **An administration page open to everybody is only looked at.** On a shared site the draft had listed the forms of
  `/admin` ("Initialize", the site's settings) for testing. When a page of that kind opens without signing in, no step and
  no trial touch sends its forms, and buttons such as "Clean", "Shutdown" or "Reset database" are pressed nowhere.
- **A site that keeps its pages after the `#` is learned page by page.** `/#/contact` and `/#/product/17` used to be one page
  with `/`, so their forms were never tried.
- **Accounts you gave are used by a draft although the site has a sign-up.** Its testers opened accounts of their own
  before; now each of your accounts serves one tester and the rest are visitors.
- **The explorer passes on what the AI sees wrong on a page.** A misspelled word or an active button under "Out of stock"
  is a line of "Kəşfiyyatçının gördükləri", marked as something a person must look at. Code checks that the quoted text is
  really on the page. The AI's answer about a page has the new field `problems`.
- **A page that answered with an error is named.** When a brick stops on such a page, its message starts with
  "The page /contact answered 404"; when it goes on, the answer is noted beside the step.
- **`read` with a pattern the page's text does not match is about the site.** It fails with `wrong_text` ("a person should
  look") instead of a tester that got lost.
- **Fewer false alarms.** A visit counter the site serves itself (`/trackevents`, `/analytics`) is no proof that a form was
  accepted, and a slow image is looked at a second time before it counts as broken. A short value typed into a field is not
  starred out inside other words any more (`1***000ms`).
- **A page of the site that answers with an error is the site's failure.** A form answered with an empty `403` was reported as
  a tester that got lost. A step that ends on a server error, or on an empty page a click or a sent form was refused with,
  now fails with the new key `error_page` ("The page POST /password answered 403") and counts as the site's.
- **A failed step says which requests failed meanwhile.** "Meanwhile: POST /api/save -> 500" stands behind its reason. A step
  that passed although the site answered `5xx` leaves a line under "a person should look".
- **A blank page is said to be blank.** Opening a page whose script never arrived used to read "OK: opened". The AI now hears
  which requests failed, and the evidence has the record `blank_page`.
- **`select` takes only the option that was asked for.** "Menecer" used to choose "Ofis meneceri" and say OK. Now the same
  text (letter case and accents aside), the option's value, or a name before a bracket ("auditor" for "Auditor (observer)")
  is chosen, and the answer names the option when it differs. Anything else fails and lists the nearest options. A scenario
  that relied on a partial name must write the full one.
- **`find_element` shows what it found in a big dialog too.** A dialog with more than 150 elements left no room for the match.
- **`junit.xml` judges a step by its own result.** A step that went on after an inner action failed was a failed test there and
  a passed one in the report. What went wrong inside is in its `system-out`. The report's "Səbəb" line counts a failed step
  once, not once more for each action inside it.
- **The message about a busy evidence folder says how to run beside it.** Set `PETEK_EVIDENCE_DIR` and `PETEK_DB` to other
  places for the second run.
- **A flow can go back and point.** Two new flow steps: `back` is the browser's back button, `hover: "#row"` puts the pointer
  on an element, for buttons shown only then.
- **An account that cannot sign in is said first.** When none of the accounts you gave got in, `petek test` used to end like a
  whole test of a small site. Its result and the report now start with that fact.
- **`double_click` judges forms without a free text field.** They are told by the address, phone number or name typed into them.
  A button the page keeps disabled until the form is right counts as a refusal and is not waited for.
- **Addresses your own proxy blocks are not the site's errors.** `ERR_TUNNEL_CONNECTION_FAILED` is left out of the console
  errors.
- **New setting `PETEK_BROWSER_LOCALE`.** The testers' browsers ask the site for this language (`en-US`); the default stays
  `az-AZ`.
- **`pacing.action_gap_ms` holds for `run` steps too.** It only kept the AI's actions apart, so a site with request limits
  still answered `429` to the steps done by code.
- **A page built in the browser is read when it has drawn itself.** Checks used to read some of these pages while they
  were still empty and reported "no main heading" or a shared title on a healthy site, and the explorer missed what the
  page would show. Pətək now waits until the page's own calls are answered and it shows something, for at most 4 s; a
  page that is ready at once costs no more than a fifth of a second. False alarms of this kind disappear from your report.
- **A run without a scenario tries forms on objects your site lists.** Signing up for an event or commenting on a post was
  skipped, because no step could create the event. The draft now opens the first one of the list, written as the page
  `/>/events/*` ("on `/`, the first link to `/events/...`"); your own `run:` steps can use it too. Up to three such pages are
  also looked at by `site_health` and `page_checks`.
- **A run without a scenario tries the sign-in, sign-up and payment forms.** On a site that is yours (or local) the draft
  sends the sign-in form empty and with a wrong password (`wrong_login`), and the sign-up form empty, with a wrong address
  and with two different passwords (`empty_form`). It opens about ten test accounts with addresses of the test mail domain
  and types one wrong password for a given account. A site whose owner has not proved it is theirs still gets a run that
  only reads. Forms sent wrongly by code no longer take places among the draft's ten ideas, and a form with a text of the
  user's own is pressed twice whatever its button says ("Pay").
- **Several forms on one page without `<form>` are told apart.** A payment and a card limit on one page used to be read as
  one form with the last button. Each button now sends the fields of the part of the page it stands in.
- **New run function `wrong_login`.** `run: {function: wrong_login, args: {page: /login, submit: "#in"}}` fails with
  `wrong_login_accepted` when the site lets somebody in with nothing typed or with a wrong password.
- **`empty_form` knows more forms.** Another password in "repeat the password" is `password_mismatch_accepted`. One more
  than a number field takes, and more money than the balance the page shows, are `wrong_number_accepted`. A form of numbers
  alone and a page that answers without a server are judged too.
- **`empty_form` sends wrong numbers.** In a field that counts something it sends `-2`, and one more than the page says is
  left ("Free seats: 30"); a site that takes either fails with `wrong_number_accepted`. When what is left stays the same
  after the form took one, it is `left_unchanged`. It leaves up to four more test objects on the site per such form.
- **`search_form` tries filters and sorting by price.** `filter_ignored`: the same list after choosing a filter that some
  entries do not fit. `wrong_sorting`: "cheapest first" over prices in another order. Both speak only when every entry of
  the list says enough to tell.
- **New run function `edit_form`.** `run: {function: edit_form, args: {page: /orders, submit: "#save"}}` changes one field,
  saves, opens the page again and fails with `edit_lost` when the change is gone; otherwise it changes the field back, reads
  it again and says so when the old value could not be put back. Drafts write it for every button that saves a change, and
  with `fields: numbers` where the object is not their own: a text that was there before the run is never typed over.
- **`page_checks` reads more.** `next`: the next page of a list shows the same entries again. `objects` also compares the
  entry's price and date with the object's own page. `totals` judges each of several orders on one page. `leaks` finds
  `&amp;` where a visitor should read `&`. A run that was green can turn red here.
- **`site_health` finds a button nobody can press.** The check `mobile` now also reports a button that lies under
  something fixed to the phone's screen wherever the page is scrolled. Dialogs and consent bars are not told.
- **A step that could not judge is skipped, not passed.** `double_click`, `empty_form`, `edit_form`, `search_form` and
  `wrong_login` used to count as passed when they could not tell what the site did with the form. They now count as
  skipped, and the report lists them, with the reason, among what the run did not check. A run stays green with them.
- **Forms with amounts are filled in properly.** Fields the page means for a number (its keyboard, its pattern, or a number
  that stands in it) got a text and the site refused the form. They now keep the number that stands there, or get the
  least the field takes. A slider is left alone; it used to end `empty_form` with "Malformed value".
- **A flow's `read` takes what stands in a field now.** It used to read the value the page was sent with, so a typed or
  worked-out amount was missed. For a choice it reads the words of what is chosen. `check` also sees a box the page itself
  ticked.
- **`page_checks` compares a list with what the page says about it.** Three new checks, on unless you name your own
  `checks`, and only on the desktop. `counts`: "6 requests in total" above a list of five. `order`: "newest first" above a
  list that starts with the oldest. `objects`: an entry whose link opens another entry's page. Each speaks only when the
  page itself makes the claim and the whole list is shown; a list in pages or shown in part is not judged. A run that was
  green can turn red here.
- **Drafted scenarios double-click the button that creates something.** The new run function
  `run: {function: double_click, args: {page: /orders, submit: "#send"}}` fills the form in, presses its button twice as an
  impatient visitor does while the answer is on its way, and reports `saved_twice` when the list then has the same thing
  twice. A button that is disabled by the first press passes. The explorer writes it where it had no way to count the
  objects before. It leaves another test object on the site per form.
- **One defect is one line in the report.** When a check of a step failed and the tester reported the failure of the same
  step too, the report had two findings. Now the check's finding carries the tester's words in its note.

## 0.11.0 (2026-12-29)

Defects that no check found so far: one click that saves two orders, an order that is shown but not kept, a form that is
taken without its name or with a wrong e-mail, a search that changes nothing, and `undefined` where a value belongs.

### Changes you will notice

- **Drafted scenarios check that what they create is kept, and kept once.** The step that creates something now ends with
  the new assertion `saved_once: {text: "... {pass}", within_s: 10}`: the text is shown, no list has two rows of it that
  say the same but for their numbers, and it is still there after the page is loaded again. A step of your own needs the
  line added. Write it last: it loads the page again. When the tester itself sent the form twice the check is inconclusive;
  when the reload cannot decide (the text was in no list, the page opened another view, or shows only a part of its list)
  the note says so and nothing is failed.
- **Drafted scenarios send each form empty.** The new run function
  `run: {function: empty_form, args: {page: /order, submit: "#send"}}` sends the form with its text fields empty and then
  filled in, without the AI, and reports `empty_form_accepted` when the site did the same both times. When the empty form
  was refused, up to three fields the page needs (required, starred, a name or a title) are left empty one at a time.
  Fields the page calls optional, coupons and remarks beside other fields are filled both times. When the filled form was
  not clearly accepted either, there is nothing to compare with, and the step says that it could not judge. The explorer
  writes this step for its `BOUNDARY` idea, which was always skipped before; how long an input may be is still not
  tested. It leaves a few more test objects on the site per form.
- **Drafted steps on one object work on sites that go back to the list after creating it.** Such a step ("close this
  request" on `/requests/{id}`) failed every time, also on a healthy site, because no address named the new object. Its id
  is now read from the link in the list row that shows the created text. Your own scenarios can use it too:
  `emits: {event: x_created, id_from: {link: {text: "... {pass}", regex: "/requests/([^/?#]+)"}}}`.
- **`empty_form` also sends a wrong e-mail address.** A form that takes `wrong-address` in its e-mail field just like a
  real address fails with `wrong_email_accepted`; when an empty field was taken too, the one failure names both.
- **Drafted scenarios try the search.** The new run function
  `run: {function: search_form, args: {page: /orders, submit: "#find"}}` searches for a word nothing has and for a word of
  the list, without the AI, and reports `search_ignored` when the page stays the same both times. Without a list of
  objects to compare, the step says that it could not judge.
- **`page_checks` finds a program's words on the page.** The new check `leaks`, on unless you name your own `checks`,
  reports `undefined`, `NaN`, `[object Object]` and `{{name}}` where a value belongs. A page that speaks of programming is
  not judged. A run that was green can turn red here: the words were on the page before, and nothing read them.
- **One defect is no longer counted twice when a later step needs the object.** When the step that creates an object
  failed, the steps about that object are skipped with `creator_failed` and the name of that step, instead of failing with
  `template_error`. When the creating step passed and there is still no id, they fail as before.

## 0.10.0 (2026-12-29)

Faster runs, and more of what is wrong on a site found, with a scenario and without one.

### Changes you will notice

- **The AI sees what the site answered in its very next decision.** A `do` step read the page right after a click, so a
  message that came 50 ms later or more ("this name is taken") reached the AI one decision late, after it had acted on
  the old page. The tester now waits until what the click, the form or the key press asked the site for is answered, at
  most 2 seconds, and only then takes the screenshot and reads the page, once instead of twice. A request that was open
  before the action (a long poll) is not waited for; an action that sends nothing costs 0.1 s, plain typing nothing. A
  message drawn by a timer alone, or an answer slower than 2 seconds, still needs a `wait_text`. What an action changed
  ("New text: ...") is in the AI's next question and no longer in the step's own detail.
- **`PETEK_LLM_CONCURRENCY` that is not set follows the testers.** It was 6. It now starts with 6 AI calls at once and
  opens more while testers wait for one: up to 24 with an API, 6 to 12 by processor cores with a CLI provider (each call
  is a process on your machine), 6 with a model served from your machine. The number of calls does not change, they only
  wait less. A `.env` that says `PETEK_LLM_CONCURRENCY=6` (the old example did) stays at 6: empty it to get this.
- **A rate limit of the AI provider slows the run down instead of being hit again and again.** The calls allowed at once
  are halved, never below 1, and come back one by one while the provider answers; a number you set is the upper bound.
- **An error of the page's own code after an action is told.** A button whose script fails looks like one that was not
  pressed. The error's first line now joins the step's detail and the AI's next question, once per error and step; the
  AI names it in its summary and reports a problem when the page does not show what the action should have done.
- **A step that passed can still bring a finding: what the page itself reported.** After a `do` step or one of your
  flows, an uncaught error of the page's code is kept, and in a flow also an error text beside the success it waited
  for ("Order taken" with "Error: payment failed" under it), unless the scenario itself speaks of an error. Both become a
  finding to look into (`page_errors`); the step and the run stay passed.
- **`page_checks` adds up totals.** The new check `totals`, on by default and in drafted scenarios, reports a total that is
  not the sum of its lines (`2 x 3 AZN`, `1 x 4 AZN`, `Total: 11 AZN`). A page with any other amount on it, such as a
  delivery fee, a discount or a price without its quantity, is not judged. A scenario that names its `checks` runs as before.
- **The explorer says which button is gone.** A button the exploration before this one saw, on a page both opened as the
  same visitor or role, is a finding when it is missing now. The first exploration of a site has nothing to compare with.
- **The release bundles start faster.** The Playwright driver is shipped unpacked in `driver/` instead of being unpacked at
  every start, and on Linux and macOS `lib/petek.aot` holds the classes ready to use. On a 4-core machine `petek --help`
  took 0.27 s instead of 0.64 s, and a short run of three steps 5.1 s instead of 7.0 s. The archive is about 14 MB larger.

### Fixed

- **The explorer no longer spends its pages on addresses it only guessed.** `/login`, `/register`, `/signup` and `/join`
  are tried after the site's own first page, and one that is empty or shows a page already seen is dropped: it takes no
  page of the budget, costs no AI question and makes no finding.
- **One button is one action.** A button found both in the code and by the AI was listed, tried and drafted twice.
- **A page that stays empty is reported as empty, not as slow.** The explorer's own wait for such a page was counted as
  the site's loading time.
- **A drafted "create" step checks the record where it is listed.** When the form's page was not seen listing what it
  creates, the tester is told to open the list and look there; the step used to pass although nothing was kept, or fail on
  a healthy site.
- **An owner account signs in without a written profile.** The explorer signed in only through the contract's own form.
  When nobody wrote a login, it now uses the form its visitor walk found, also one on the site's first page.
- **A tester does not wait for a call of the page it left.** A visitor counter sent while a page closes gets no answer the
  browser tells about; it counted as unanswered on the next page and cost every action there the full 2 seconds.
- **`site_health` and `page_checks` work behind a company proxy.** The pages opened through `HTTPS_PROXY`, the direct
  checks of their links did not and failed with an unknown host. `NO_PROXY` holds for both, and a tester's own proxy
  (`PETEK_PROXIES`) wins over it.
- **`page_checks` takes `#/orders` and `#!/orders` for what they are,** addresses inside a single-page application, not
  anchors missing from the page.

## 0.9.0 (2026-12-28)

The answer to the testers' runs on 0.7.0 and 0.8.0: an API on its own host, sign-ins that end early, page times, long
pages, known issues, exact texts and script-made rows.

### Changes you will notice

- **Some green checks turn red: errors of an API on its own host now count.** When `target_profile.api_prefix` is a full
  address (`https://api.example.com/v1`), what the pages send there is watched like the site itself. A `429` from it is
  waited out and reported as `rate_limited`, a `500` during `login` with `expect: refused` is a broken site and no longer
  a pass, a race and a forbidden action are decided by what the API answered, and `site_health` reports its failed and
  slow requests. Answers the browser hides from the page because they carry no CORS headers, refused preflights
  included, are read too. Watching allows nothing: the production-host guard and the ownership proof are as they were.
- **An API you did not declare is named.** When the pages call other addresses and `api_prefix` is no full address, the
  report says which, and asks you to declare the one that is your API. `login` with `expect: refused` fails with
  `missing_prerequisite` and names the address when that address answered with a server error and the site itself
  answered nothing: Pətək cannot tell a refusal from a breakdown there. Errors of analytics services change nothing else.
- **A refused sign-in ends about 2 seconds after the site says why.** A `wait_for` or `expect_url` whose `fail` names an
  `error` element used to wait out its whole `timeout_s`. It now ends once that element shows a text that was not there
  before the click and has stood unchanged for 2 s, if the success sign is still missing and the page awaits no answer
  from a server. Point `error` at a place that shows errors only: a note such as "signed in, one moment" that stays there
  for 2 s ends the wait as well. The same holds for the contract's
  sign-in and for the explorer in the panel, which now also repeats the site's words.
- **Every page a tester opens is timed.** Until now only `site_health` with `checks: perf` timed pages. The report's
  "Səhifə sürəti" now lists each page of the site a step loaded, and `petek compare` sets them against the earlier run: a
  page that got more than 25% and at least 300 ms slower counts as worse, so `compare` can exit with 1 where it said
  nothing before. An address is named without its query and ids (`/orders/{id}`); a page answered with an error is not
  timed. When a site changes its screen without loading a page, the time until the screen's content settles is shown
  apart ("Ekran keçidləri"); it is an estimate and never makes a comparison worse. Timing never fails a
  step; it costs a few round trips to the browser, about 25 ms per action on a local site. The `page_timing` table has a new column `screen_ms`, and `petek --json compare` a new list `screens`.
- **The AI can read a long page to its end.** It saw the first 4000 characters of a page's text and had no way to the
  rest. Text cut short now says its real length and names the new tool `read_page`, which shows the next part in the next
  turn (a short page's text is unchanged). The page text the AI reads is `Page format: 4`.
- **"The site broke instead of refusing" is the site's fault in the report.** `login` with `expect: refused` that met a
  server error failed with `login_failed`, which the report counted as the tester's own failure. It is now
  `unhealthy_page`, a defect of the site.
- **Rows and cards that only a script makes clickable are on the list.** A table row whose click is handled by the
  page's script was invisible to the AI, so it could not open the row. The outermost element with a hand cursor
  (`cursor: pointer`) is now listed as `[7] clickable "Leyla Əliyeva Sales"`. On a page with more elements than fit, such
  rows never push the page's own buttons, links and fields off the list. A site that shows no hand cursor over its rows
  still hides them from the list.
- **`wait_text` says when it found only a part of a longer word.** "Ad boş ola bilməz" was "visible" on a page that said
  "Soyad boş ola bilməz", so a wrong message passed for the right one. The AI's answer now adds that the text stands only
  inside longer words and names `exact`, below.
- **A run can pass with known issues.** Only when the scenario says so (`known_issue`, below): a scenario without such a
  note ends exactly as before.

### New

- **`known_issue`: a difference you already know about does not turn the run red.** Write it beside the one check that
  fails:

  ```yaml
  assert:
    - visible_text: {text: "Sales department"}
      known_issue: {id: "BUG-12", reason: "A number shows instead of the name", until: "2027-01-31"}
  ```

  While the note holds, that check failing is shown apart ("Bilinən fərqlər") and the run passes ("keçdi, 1 bilinən
  fərqlə"). Everything else still fails the run: another check of the same step, the step's own action, a check that
  could not look at the site. When the check passes again, the report asks for the note to be removed. After `until`,
  which is mandatory, the check fails as any other. It works for every kind of check and for `db_checks`. A
  `latency_max` after a known missing `visible_text` is skipped. `petek compare` has a new change `KNOWN_ISSUE`, which is
  no regression; `petek --json run` has `knownIssues` and `fixedKnownIssues`, `junit.xml` a `known_issues` property. The
  `assertion` table has three new columns `known_issue_id`, `known_issue_reason`, `known_issue_until`, and `verdict` a new
  value `KNOWN_ISSUE`.

- **`exact: true`: whole words only.** `visible_text` and `not_visible` in a scenario, and the AI's `wait_text`, accept
  it: `visible_text: {text: "Ad boş ola bilməz", exact: true}` is not satisfied by "Soyad boş ola bilməz". Upper and
  lower case stay alike. Without it a part of a word is enough, as before.

### Fixed

- The log no longer repeats `snapshot mismatch … reaction=log-and-continue` after every action. It was no fault: the
  page simply changed. The line is on the `DEBUG` level now, and a step's last line counts the changes.
- The explorer no longer proposes actions for script-made clickable elements without an id: it addressed them by a
  selector (`role=clickable`) that can never match.
- `site_health` and the report count a request once when it was answered with an error and its body then broke off or was
  not read: it was listed twice, by its status and as `net::ERR_ABORTED`.
- The quick example in both READMEs wrote `visible_text` and `latency_max` in a form `petek plan` refuses.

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
