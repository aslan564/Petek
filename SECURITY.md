# Security policy

Pətək drives real browsers against real systems with real credentials, and it hands page content to an AI. Its
security posture is therefore part of the product, not an afterthought. This document is the threat model, the
controls in place, the hardening still planned, and how to report a vulnerability.

## Reporting a vulnerability

Please do **not** open a public issue. E-mail **aslanovaslan165@gmail.com** with the affected version (commit),
steps to reproduce and impact. You will get an acknowledgement within 72 hours and a fix or mitigation plan within 14
days for confirmed issues. Credit is given in the release notes unless you prefer otherwise.

Supported: the `develop` branch and the latest tagged release. Older branches (`petek-mvp*`) are kept as history and
receive no fixes.

## Assets and trust boundaries

| Asset | Where it lives | Who may see it |
|---|---|---|
| Test token (`PETEK_TEST_TOKEN`), AI API keys, identity secret | `.env` (git-ignored), process environment | The harness only |
| Test identities' passwords | Derived at run time (HMAC of the identity secret) | The harness; typed into the browser by the harness |
| Page content, screenshots, DOM snapshots | Evidence directory, SQLite | The owner; the AI sees redacted snapshots |
| The target system | Staging with test mode; production refused by default | Agents through the browser; the harness through `/test/...` |
| The panel | Loopback HTTP on the owner's machine | The owner's browser |
| The way out of a copy of the browser (`OnlyWayOut`, `control_checks`) | A SOCKS5 port on loopback, open for the seconds a page needs to open | The copy; it has no password (Chromium knows none for SOCKS), so until the first press another user of the same machine could reach the network through it, behind a proxy with the owner's proxy account |

Trust boundaries: the AI is **untrusted** (it may hallucinate or be prompt-injected by page content); the target is
**semi-trusted** (its pages are untrusted input, its test API is trusted only for `is_test` companies); the operator is
trusted.

## Controls in place

**Secrets (AGENTS.md rule 10)**
- Every secret is a `Secret` value: `toString` prints nothing, configs print `set`/`unset`, URLs are printed with
  credentials masked.
- The AI never receives a password: agents type the placeholder `{self.password}`, the harness substitutes it in the
  browser. Text taken from the page (dialog messages, ARIA snapshots) is masked for values the session typed into
  secret fields before it reaches evidence or the AI.
- Evidence passes `SensitiveText` (`core/security`): the values of secret link parameters (`token`, `code`, `key`,
  `secret`, `signature`, `otp`, …), JWTs and long random path segments are stored and shown as `***` in steps,
  findings, assertions, text artifacts and the log (`%maskedMsg`, `MaskedMessageConverter`), also inside a
  percent-encoded address such as a sign-in redirect (`next=%2F%3Ftoken%3D…`), and a run stored before that rule is
  masked when its report is built.
- Triage and explorer prompts pass through redactors (`SecretRedactor`, `PromptRedaction`, `TextRedactor`) that strip
  configured secrets and known key formats.
- Logs use MDC (`run_id`, `agent_id`) and never carry secrets.

**Target safety (rules 8)**
- Site ownership (ADR-0012, `features/ownership`): Pətək writes (runs, registrations, the explorer's role and trial
  phases) only on a site whose owner published the code `petek verify` prints, as `/.well-known/petek-verification.txt`
  or as the DNS TXT record `_petek-verification.<host>`. The code is an HMAC of the host under the identity secret; a
  proof older than 30 days is checked again. Loopback, `*.localhost`, private and link-local addresses are exempt. An
  unproved site is only read anonymously: the explorer, and a visitor run (`VisitorRun`: visiting testers only, as many
  as the owner chooses, only read-only `run` steps, no AI step, no check that writes or needs the test API); `petek run`, the panel and MCP
  refuse every other campaign there. The one exception is a site that exists to be tested by anyone: its own file
  `/.well-known/petek-open-testing.txt`, or Pətək's reviewed list. The list's address is fixed in the code, so no setting
  or scenario can declare somebody else's site open; hosts match exactly and an unreadable list opens nothing. There at
  most 10 testers are live at once, without proxies and without the pages `robots.txt` closes. Otherwise use it only on a
  pre-production or staging site you own, with test accounts only — never a real user's account.
- `TargetPolicy` refuses hosts in `PETEK_PRODUCTION_HOSTS` unless `PETEK_ALLOW_PRODUCTION=true`; the refusal names
  both variables. `petek doctor` and the panel apply the same policy to every URL the operator enters.
- Oracle writes, seeding and teardown work only on companies the test API flags `is_test=true`; the explorer's trial
  touch additionally requires the operator's explicit permission and a confirmed test target.
- The `/test/...` API is addressed only at the configured target (or `PETEK_TEST_API_URL`); redirects are not
  followed, so the token never travels to another host.

**AI containment (rules 2, 3, 6)**
- One structured JSON decision per step, validated in code against the action whitelist (`AgentAction`); anything
  else is rejected. The model never measures time and never evaluates an assertion.
- An AI command-line tool is started via `ProcessBuilder` with an argument list (no shell), inside a fresh empty
  temporary directory, with the variables named in `PETEK_LLM_ENV_UNSET` removed from its environment. Pətək's own
  variables (`PETEK_*`) never reach any tool. The agents Pətək knows by name only answer: Codex runs `--sandbox
  read-only`, Gemini gets a settings file that excludes every built-in tool and disables MCP servers, extensions and
  YOLO mode, OpenCode gets `OPENCODE_PERMISSION` denying every tool, and both see only the system variables (`PATH`,
  `HOME`, locale, proxies, certificates) plus their own login. OpenCode reads the prompt from an owner-only file, not
  from its argument list. Which arguments a tool Pətək does not know by name gets is the owner's `PETEK_LLM_ARGS`.
- Page content is presented to the model as data with explicit framing; instructions found on pages are never
  executed — the model can only pick a whitelisted action, and the harness executes it.

**Tester isolation (rules 7, 9; docs/requirements/R01 "Isolation guarantees")**
- Every agent has its own browser context (cookies, storage) and its own Playwright instance on a single-thread
  dispatcher; sessions never share objects. JavaScript dialogs are accepted and recorded, never forwarded.
- An agent's runtime knows its colleagues as `Colleague` (name, role, e-mail) — never their password or phone. Values
  the testers share (`company_code`, invite links) are write-once; `{last_id}` never resolves to an object a colleague
  created concurrently; only the admin may create or seed the company (campaign validator).
- Saved storage states (live cookies, localStorage and the tabs' sessionStorage, which may hold a site's login token)
  are written `rw-------` into a `rwx------` directory, one file per run and agent.
- Injected page scripts (`features/browser/src/main/resources/**/*.js`) blank secret field values before serialising
  DOM snapshots.
- Proven at scale: `TesterIsolationAtScaleTest` (1 000 testers through the real orchestrator on every build, 5 000 in
  CI) and `BrowserIsolationAtScaleTest` (real Chromium contexts, 30 in CI, measured up to 60).
- `PETEK_TEST_API_URL` is judged by the same production-host policy as the target: the test API writes and deletes.

**Panel**
- Ktor CIO bound to `127.0.0.1` only; `Host`/`Origin` headers must be local; every request, reads included, needs the
  per-start secret: the link the console prints and opens (`http://127.0.0.1:7070/?token=…`) signs the browser in with
  an `HttpOnly`, `SameSite=Strict` cookie and drops the secret from the address, a program sends `X-Petek-Token`; so
  another account on the same machine reads neither the page nor the board, the reports or the files. Every non-GET
  request also needs `X-Petek-Token`; inline scripts carry a nonce; tester e-mails are masked in views.
- The setup page `petek panel` shows without a configuration (one question: which site) follows the same rules; it
  writes `.env` only when none exists, `rw-------`, and only for a site that answers.

**Supply chain**
- Dependencies are pinned in `gradle/libs.versions.toml`; the Gradle distribution is checksum-verified; Mailpit is
  pinned and bound to loopback; Kotlin warnings are errors; adding a library requires the owner's approval (rule 11).
  `scripts/check-dependencies.py` fails when a shipped library, also one another library brought in, has a known
  vulnerability; it runs when the versions change and before each release.

## Planned hardening (docs/PLAN.md, Pətək 2)

- Faza 9: provider-neutral key redaction (`sk-`, `AIza`, `gsk_` …); `auto` detection reads host instruction files as
  markers only and never executes their content.
- Faza 10: owner-provided accounts stored as `.env` references, never in the database; a manual-OTP path that keeps the
  code out of logs; capability probe that records CAPTCHA/rate-limit signs instead of fighting them.
- Faza 11: the MCP server on stdio/loopback only; write tools gated by the same `allowWrites` and target policy.
- Faza 12: signed release artifacts; SBOM; `--ci` mode with no interactive secrets.
- Faza 14: correlation id header per agent request (`X-Petek-Correlation-Id`) so the target's own logs can be joined to
  evidence without Pətək reading them.

## Out of scope

Pətək is a testing tool, not a security scanner. It does not attempt exploitation, denial of service or credential
attacks against the target, and it must not be pointed at systems you do not own or have permission to test.
