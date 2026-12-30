# R12 — Security: secrets never leak, the AI is contained, the panel is local, the supply chain is pinned

**Status:** Implemented (baseline) with a hardening roadmap · **ADRs:** 0004, 0007 · **Policy:** `SECURITY.md`

## Requirement

The owner's words: "təhlükəsizliyi tam təmin olunmalıdır". Pətək handles credentials, drives browsers against real
systems and feeds page content to an AI; none of that may leak a secret, harm a system it was not pointed at, or let
page content or the model steer the tool.

## Architecture

| Threat | Control | Where |
|---|---|---|
| Secret in a log, report or prompt | `Secret` wrapper; configs print set/unset; redactors for triage and explorer prompts; `SensitiveText` masks link secrets (`?token=`, `code=`, `key=`, JWTs, long random path segments, also percent-encoded inside a redirect's `next=`) in the log, every step, assertion, finding and text artifact when written and again when read, so reports, `share.html`, JUnit, SARIF and `petek findings` never show a confirmation or reset link's token, also for older runs; `{self.password}` placeholder; secret-field masking in DOM snapshots and dialog text; the token a page signs its calls with (`PageCredentials`) is learned only from the page's own calls to the target (or to the site's API host a full `api_prefix` names), sent back only to the origin it went to and masked like a typed password | `core/security` (`SensitiveText`), `evidence` (`SensitiveEvidence`), `scenarios` `TextRedactor`/`SecretRedactor`, `explorer` `PromptRedaction`, `browser` JS probes |
| Writing to somebody else's site | Site ownership proved by a `/.well-known/petek-verification.txt` file or a `_petek-verification.<host>` DNS TXT record (HMAC of the host with `PETEK_IDENTITY_SECRET`), remembered 30 days; loopback and private addresses exempt; unproved sites are only read; teardown outside the gate by design (ADR-0012) | `features/ownership`, `app` (`RunCommand`, `PanelTargets.owned`, explorer) |
| Wrong target / production | `TargetPolicy` + `PETEK_ALLOW_PRODUCTION`; `PETEK_TARGET` overrides scenario targets; same policy in CLI, doctor, panel; during a run testers stay on the target's and the allowed hosts (`allowed_hosts`), a page that leaves is brought back, nothing is done inside a frame of another host, and no browser context opens a production host or writes to one (Faza 24.9); hosts compared normalized (`ProductionHosts`: case, trailing dot, IDN) and an unreadable web address counts as production (fail closed) | `core/security`, `app`, `agent`, `browser` |
| Destructive writes on real data | Oracle and teardown only on `is_test=true`; trial touch needs permission and a confirmed test target (the test company, or on a site without companies the explorer's own new account on a proved or local site); token only to the configured API base, no redirects | `oracle`, `explorer`, `app` |
| Prompt injection from pages | One structured decision validated against the action whitelist; the harness executes; page text is data | `agent`, `llm` |
| AI contacting real people | A typed e-mail address must be the tester's own, a colleague's or in the test mail space (the catch-all domain, or the `+` addresses of the owner's inbox); a typed international phone number (`+` and digits) must be the tester's own (the roster carries no colleague's phone). Anything else is refused before it reaches the page, so no task makes the site write to or text a third party (`ContactPolicy`, Faza 24.3). A number written without `+` (local format) is not recognised as a phone | `agent` |
| AI process escaping | An AI command-line tool Pətək does not know by name runs with the owner's arguments only; the known agent CLIs get no tools (Codex `--sandbox read-only`, Gemini a settings file excluding every built-in tool, MCP and extensions, OpenCode `OPENCODE_PERMISSION` denying everything) and only system variables plus their own login; no tool ever sees `PETEK_*`; OpenCode's prompt is an owner-only file, not an argument; `ProcessBuilder` without a shell; `PETEK_LLM_ENV_UNSET` removes variables; fresh empty temp dir; kill tree on timeout | `llm/infrastructure/cli` |
| Panel abuse from another site or another account on the machine | Loopback bind; local `Host`/`Origin` only; the per-start secret on every request, reads included (the printed link `/?token=…` sets an `HttpOnly`, `SameSite=Strict` cookie, programs send `X-Petek-Token`; `PanelAccess`); `X-Petek-Token` on non-GET as well; script nonce; masked tester e-mails | `dashboard/infrastructure` |
| Cross-session leakage | One browser context and one Playwright per session on its own dispatcher; colleagues known without secrets (`Colleague`); shared values write-once; `{last_id}` never a concurrent colleague's id; admin-only company setup; storage states `rw-------` (see R01 "Isolation guarantees", proven at 5 000 fake and 60 real sessions) | `browser`, `agent`, `orchestration`, `campaign` |
| Dependency compromise | Pinned versions in the catalog; wrapper checksum; Mailpit pinned and loopback; new libraries need approval; `scripts/check-dependencies.py` compares every shipped library with a public vulnerability database | `gradle/`, `docker-compose.yml`, rule 11 |

## Verification

- `core`: `Secret` and `TargetPolicy` tests. `app`: `ConfigLoaderTest` ("the printed configuration never shows a
  secret"), `TargetGuardTest`, `DoctorCommandTest` (token never echoed). `llm`: `GenericCliProfileTest` (argument
  list, environment removal, no `PETEK_*`), `CliAgentProfilesTest` (Gemini and OpenCode get no tools, a minimal
  environment, and OpenCode's prompt is a private file). `dashboard`: `DashboardServerTest`/`PanelHttpTest` (origin and token checks).
  `browser`: secret-field and dialog masking tests; `PageCredentialsTest` (only the page's own calls to the target
  teach, nothing goes to another site) and the real-browser token probe (`PlaywrightBrowserSessionTest`). `scenarios`: redactor tests.

## Limits to know

- `names_user: false` in a target profile (no element with only the user's name is known) means that a sign-in is
  recognised by the sign-in form going away. Whose session it is cannot be checked then, so name `session.user_name`
  whenever the site shows it: only that proves that no tester works as somebody else.
- The flow steps `hover` and `back` go through the same browser session as every other step, so the rules for allowed
  and production hosts hold for the pages they lead to.

## Hardening roadmap

See `SECURITY.md` "Planned hardening": provider-neutral key redaction (Faza 9), owner accounts as `.env` references
and a manual-OTP path that keeps codes out of logs (Faza 10), MCP on stdio/loopback with the same write gates (Faza
11), signed artifacts and SBOM (Faza 12), correlation ids instead of reading target logs (Faza 14).
