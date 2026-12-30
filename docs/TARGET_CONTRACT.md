# Target contract

What a target site offers so Pətək can test it deterministically. The fake target
(`testing/fake-target`) implements exactly this contract and is used by the e2e tests
(`scenarios/contract-demo.yaml`). Every path and selector can be overridden per campaign under `target_profile:`
(`paths`, `selectors`); the defaults below come from `TargetProfile.DEFAULT_PATHS` / `DEFAULT_SELECTORS`.

The company model below (an owner who creates a company, managers and employees who join by invitation or company
code, departments) is this contract's own model, not what Pətək assumes of a site (Faza 25.1): a campaign or draft uses
it only when the target profile says `tenant: company`, or when the explorer saw the site's own way into a company, a
form to join with an invitation or code and a signed-in role that hands them out, and the test API can seed the test
company. A test API alone means oracle checks and teardown, nothing about the site's gate. Nor is any resource assumed
of it (Faza 25.2): a draft checks `/test/<resource>/...` only for a resource whose `latest?by=` answered the explorer's
trial touch with the object it had just created; the announcements and tickets below are this contract's resources.

The contract is the default, not a requirement: a site whose flows differ describes them under
`target_profile.flows` (sign-up, join by invitation or company code, login, identity check; docs/ARCHITECTURE.md
"Target flows"), with `local_storage`, `dismiss` for overlays and `api_prefix` for its regular API. The flows of §2
below are `TargetProfile.DEFAULT_FLOWS`. `docs/examples/company-portal.yaml` describes such a site this way.

## 1. Test mode (staging only)

- `TEST_MODE=true` exists only on staging, which has its own database. Production has no test endpoints.
- Outgoing SMTP goes to Mailpit (`:1025`). The SMS provider is off; phone OTPs are read from `GET /test/otp/{phone}`.
- A company created by an `@<PETEK_MAIL_DOMAIN>` owner gets `is_test=true`. Test endpoints and teardown only work on such companies.
- Rate limits and CAPTCHA are off for test IPs (allowlist).
- Every `/test/...` call must carry `X-Test-Token: <PETEK_TEST_TOKEN>`. Otherwise the response is `401`.

## 2. UI flows and `data-testid`s

Selectors are `[data-testid="<id>"]`. Elements that show an object carry `data-id="<object id>"`.

| Flow | Path | Elements (data-testid) | Result |
|---|---|---|---|
| Owner sign-up | `/register` | `register-name`, `register-email`, `register-phone`, `register-password`, `register-company`, `register-submit` | redirect to `/verify?email=…`; an e-mail with a 6-digit code is sent |
| E-mail code | `/verify` | `verify-code`, `verify-submit` | on success either the phone step (below) or the home page |
| Phone OTP (optional) | `/verify/phone` | `verify-phone-code`, `verify-phone-submit` | home page; the code comes from `GET /test/otp/{phone}` |
| Login | `/login` | `login-email`, `login-password`, `login-submit`, `login-error` | home page |
| Join with company code | `/join` | `join-company-code`, `join-name`, `join-email`, `join-phone`, `join-password`, `join-department` (select), `join-submit` | redirect to `/verify?email=…` |
| Accept invitation | `/invite/{token}` (link from the e-mail) | `invite-name`, `invite-phone`, `invite-password`, `invite-submit` | redirect to `/verify?email=…` |
| Session | every page after login | `current-user-name` (the display name), `current-user-role`, `logout` | — |
| Company | `/company` (admin) | `company-name`, `company-code` | — |
| Navigation | header | `nav-home`, `nav-announcements`, `nav-tickets`, `nav-company` | — |
| Notifications | header | `notification-bell`, `notification-count`, `notification-list`, `notification-item` (+`data-id`) | new items appear live |
| Announcements | `/announcements` | `announcement-create` (admin only), `announcement-title`, `announcement-body`, `announcement-submit`, `announcement-item` (+`data-id`), `announcement-body-text` | — |
| Tickets | `/tickets` | `ticket-create`, `ticket-title`, `ticket-description`, `ticket-department` (select), `ticket-submit`, `ticket-item` (+`data-id`) | — |
| Ticket detail | `/tickets/{id}` | `ticket-status`, `ticket-set-in-progress`, `ticket-assignee` (select), `ticket-assign`, `ticket-approve`, `ticket-reject`, `ticket-error` | action buttons appear only for users allowed to use them |

A site that never shows the signed-in user's name in an element of its own says so in the profile:
`target_profile: {names_user: false}`. A tester is then signed in once the sign-in form is gone; whose session it is
stays unchecked, and the evidence says so.

Page looks (ADR-0014): an element that changes by itself on every visit (a clock, a rotating banner, an advert) may
carry `data-petek-mask` (optionally with a name, `data-petek-mask="banner"`); its area is not compared between
releases. The owner can name the same elements in the target profile instead (`target_profile.visual.mask`).

Real-time: the target may use WebSocket, SSE or polling. Pətək does not need to be told. It measures when a text
appears in each receiver's DOM (t1) against the harness emit time (t0). It detects the transport from network traffic
and reports it.

## 3. E-mails (Mailpit)

| E-mail | Subject contains | Body |
|---|---|---|
| Verification | `kod` or `code` | a 6-digit code (Pətək accepts 4–8 digits) |
| Invitation | `dəvət` or `invite` | a link to `/invite/{token}` |

Pətək only reads e-mails received after the run started and marks each one read after use.

Instead of Mailpit, a target in test mode may keep the mail it would send to the test domain and return it from its test
API (`PETEK_MAIL_SOURCE=test-api`): `GET /test/emails?to=<email>` answers newest first
`[{"id", "to", "subject", "text", "html", "links": [], "created_at", "read"}]`, and `POST /test/emails/{id}/read`
marks one used (without that endpoint Pətək remembers used mail itself). A flow's `email_link` may name the link by a
pattern (`set-password\?token=`) when it does not contain one of the hints above.

## 4. Test API (`X-Test-Token`; JSON; snake_case)

| Method | Path | Response |
|---|---|---|
| GET | `/test/otp/{phone}` | `{"phone": "+99450…", "code": "123456"}` or 404 |
| GET | `/test/companies?owner={email}` | `{"id": "c1", "name": "…", "code": "PTK-4821", "is_test": true}` or 404 |
| GET | `/test/companies/{id}` | same shape |
| POST | `/test/companies/seed` | body `{"company_id": "c1", "departments": ["IT", …], "invites": [{"email": "…", "name": "…", "role": "manager", "department": "IT"}]}` → `{"company_id": "c1", "code": "PTK-4821", "departments": {"IT": "d1", …}, "invites": [{"email": "…", "link": "https://…/invite/tok"}]}`. Idempotent per department name and invite e-mail. |
| DELETE | `/test/companies/{id}` | 204; 403 when the company is not `is_test` |
| GET | `/test/announcements/latest?by={email}` | newest announcement created by that user (shape below) or 404 |
| GET | `/test/announcements/{id}` | `{"id": "a1", "title": "…", "body": "…", "status": "published", "created_at": "…", "created_by": "…", "audience": ["…"]}` |
| GET | `/test/announcements/{id}/receipts` | `{"announcement_id": "a1", "receipts": [{"email": "…", "read_at": "…"}]}` |
| GET | `/test/tickets/latest?by={email}` | newest ticket created by that user or 404 |
| GET | `/test/tickets/{id}` | `{"id": "t1", "title": "…", "department": "IT", "status": "open\|in_progress\|approved\|rejected", "assignee": {"email": "…"} \| null, "created_by": "…", "history": [{"from": "open", "to": "in_progress", "by": "…", "at": "…"}]}` |
| GET | `/test/notifications?user={email}` | `{"notifications": [{"id": "n1", "type": "announcement", "object_id": "a1", "created_at": "…", "read_at": null}]}` |

## 5. Regular API used by assertions

`http_status` assertions call the target's normal API with the agent's own session cookies and, where the site signs
its calls with a token its page keeps (`Authorization: Bearer …`, a CSRF header), with the headers the agent's page itself
sent the target: Pətək never reads the page's storage, sends them only to the target's own origin and masks them in
everything it records (2026-09-30). Example:
`POST /api/tickets/{id}/approve` returns `200` for a manager and `403` for an employee. Approving an already decided
ticket returns `409`. Only one of two concurrent approvals may succeed. The prefix `/api` is
`target_profile.api_prefix` (e.g. `/api/v1`); campaign paths may write it as `{api}` (`{api}/tickets/{last_id}/approve`).
A site whose API lives on its own host gives the full address instead (`https://api.example.com/v1`, 2026-09-30): only
`http_status` checks go there, never the test API; before a run that calls it, that host passes the production-host
policy and proves its own ownership like the target (`petek verify --url https://api.example.com`), and the token the
agent's page sent that host goes back to it alone. What the pages themselves send there is watched as the site's own (its
`429`, `500`, races and refusals count), whether or not a check calls it.

## 6. A site that differs from the contract

A real site adds its test mode, test API and `data-testid`s in its own code, as far as its owner wants. Where its
flows differ from §2, the campaign describes them as flows over its current markup (`docs/examples/company-portal.yaml`);
`scenarios/contract-demo.yaml` runs against the fake target (`./gradlew :testing:fake-target:run`). Against a site
without the test API, oracle assertions are reported as `SKIPPED`, and flows that need Mailpit or `/test/otp` cannot
finish (`docs/examples/company-portal-anonymous.yaml` shows what testers can do there).
