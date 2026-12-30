# R10 — Any host AI drives Pətək (MCP, `--json`, skill pack); root cause happens in the host's repository

**Status:** Implemented 2026-09-26 (`petek init`; `petek mcp` stdio server with 25 tools over `PanelBackend`,
read-only unless `--allow-writes`; `--json` on `doctor`, `init`, `plan`, `run`, `report`, `teardown`, `findings`;
`FindingBundle` through `petek findings`; `petek dev`); `capacity`, `probe` and `smoke` still print text. Since Faza
25.3 (2026-09-29) the main path is on every face: `test_site`/`get_test`/`cancel_test` (29 tools), `petek test`
(with `--json`) and the panel's "Test et" · **ADRs:** 0009

## Requirement

Pətək should be usable "like a skill": installed into any project, started beside it, driven by whatever AI coding
agent the project uses (Codex, Gemini CLI, Cursor, Copilot or any other), and able to hand that agent the evidence of
a finding so it can locate the cause in the project's own source code and propose a fix. Pətək itself stays the
product: the panel, engine, evidence and report are Pətək's; the AI is a caller.

## Why

The owner's words: run it inside the project, the panel opens, choose the site and what to test, the engine works,
reports come out — and let the AI check the found problems at code level so root causes are confirmed. Embedding a
particular coding agent would tie the product to a vendor (R09); the host AI already has the repository open.

## Architecture (ADR-0009)

- **Tool surface (Faza 11, done).** One set of use cases (`PanelBackend`) behind three faces: the web panel, the MCP
  server and `--json` on the CLI.
  - `petek mcp` (`app/cli/McpCommand` over `PanelCore`, the panel's object graph without its HTTP server) runs
    `features/dashboard/infrastructure/mcp/McpServer`: newline-delimited JSON-RPC 2.0 over stdio, hand-rolled (the
    stdio profile is four methods; no new dependency, rule 11): `initialize` (protocol 2024-11-05, 2025-03-26,
    2025-06-18; the client's version when supported), `notifications/*` ignored, `ping`, `tools/list`, `tools/call`.
    Requests run concurrently, responses are written one line at a time; stdout carries protocol only, logs go to
    stderr and the file. `McpTools` holds the tools (30: Faza 25.3's 29 and `compare_runs`, the regression baseline of
    2026-09-30, whose `run_campaign` also takes `release`; `compare_runs.visual` is the look gate, ADR-0014) with
    JSON-Schema arguments; results are the panel's own JSON
    (`PanelJson`) as text plus `structuredContent`; a panel failure is an `isError` result with the Azerbaijani
    message, a protocol mistake a JSON-RPC error (-32700, -32600, -32601, -32602). `McpSettings.allowWrites`
    (`--allow-writes`) gates `cancel_exploration`, `approve_scenario`, `freeze_scenario`, `run_campaign`, `cancel_run`,
    `teardown` and `explore_site` with `allowWrites`; `explore_site` and `run_campaign` take `wait`. Without a `.env`
    (in the project, or in the owner's workspace `$PETEK_HOME/workspace` that the panel's first question writes, Faza
    23) the server still answers the handshake, but every tool returns `UnavailablePanelBackend.NO_TARGET`: the host AI
    asks the owner which site to test and waits (rule 12, R06). `PanelRuns` gained
    `findings(runId)` (the judged findings with A/B/C and artifact ids, whose artifacts `get_evidence` then resolves
    to absolute paths) and `teardown(runId)` (finished runs of the configured site only).
  - **The main path (Faza 25.3).** `test_site` (a write tool, with `wait`) is the panel's "Test et": explore, draft
    from that exploration only, approve and run, in one go (`PanelTestFlow`); `get_test` follows it (stage, ids, the
    run's result, a note for the owner, the report directory) and `cancel_test` stops it. Its form carries no team of
    its own, and neither does `explore_site` any more: the roles, ways in and departments are what the explorer saw.
    `petek test` is the same on the command line (exit code 0/1/2 by the run's result, 3 when it did not pass only
    because checks could not be decided, 4 when this machine could not carry it, `RunAbort.machineLimit`; `--json`).
  - `petek --json <command>` (`CliSession.json`, `PetekSubcommand.emitJson`): one document on stdout for `doctor`
    (`ok`, `checks`), `init` (`changes`), `plan` (`identities`), `run` (`runs` with `abortReason`, `exitCode`), `report` (`html`,
    `markdown`), `teardown` (`removed`, `failures`); a failure prints `{"error": ...}` and keeps the exit code.
    `capacity`, `probe`, `smoke` still print text (their JSON follows with the CI mode of Faza 12).
- **`FindingBundle`** (reporting domain, `BuildFindingBundlesUseCase`): finding + step + request/response +
  screenshot path + A/B/C + evidence tier — the one object a host AI reads to root-cause in its repository
  (`petek findings <run_id|latest> [--finding <id>] [--json]`, MCP `get_findings`). Pətək never reads the target's
  source itself.
- **Skill pack (Faza 12, done).** `petek init [--target] [--ai ...] [--force] [--dir]` (`app/init/ProjectInitializer`)
  writes `.env` from the repository's `.env.example` (copied into the app's resources by the build; never rewritten
  once present), `.petek/petek.yaml` (profile: target, health URL, mail source, scenario directory) and
  `.petek/SKILL.md` (Agent Skills front matter; roles explorer, scenario author, judge, root-cause, the command/tool
  table and the rules the agent keeps), and `.petek/TESTING.md` / `.petek/TESTING.az.md` (how to test properly: the
  repository's `docs/TESTER_GUIDE.md` and `.az.md`, copied into the resources by the build and named first by the skill
  pack, the fragment and `petek init` itself). Per agent (`HostAi`, detected by markers `AGENTS.md`/`.codex`/`.mcp.json`,
  `.cursor`, `GEMINI.md`/`.gemini`, `.github/copilot-instructions.md`; default the shared `AGENTS.md` + `.mcp.json`): a
  fragment between `<!-- petek:begin -->`/`<!-- petek:end -->` in the instruction file (appended, replaced in place on
  a re-run, the owner's text untouched), the `petek` server (`petek mcp`) merged into the project MCP file
  (`.mcp.json`, `.cursor/mcp.json`, `.gemini/settings.json`, `.vscode/mcp.json` with its `servers` key; other servers
  kept; a file that is not JSON is left alone and reported). A vendor's files are written only for an agent that is
  detected or asked for (`--ai`); Cursor's rule keeps its front matter at the top of the file, above the markers.
  Files Pətək owns are rewritten only with `--force`; `.gitignore` gains `.env` and `evidence/`. Every file is reported
  as created / updated / kept / unchanged. Rule 6 of `SKILL.md` binds the host AI to the configured site: no invented
  screens or results, no stand-in; a site that does not answer is reported; without a site it asks the owner and waits.
- **`petek dev`** starts the panel once the project's app answers its health URL.

- **Language.** Whatever text the AI writes for the owner follows the owner's language (`WorkingLanguage`, core
  domain; `PETEK_LANGUAGE`, default `auto` = the language of the owner's instructions, task or scenario, the page's
  when there is none; or a named language): the explorer's purposes and questions (`PageAnalysisProtocol.system`),
  the testers' summaries and reported problems (`PromptBuilder`), the triage rationale (`TriageOptions.language`).
  An owner who drives Pətək in English through their own AI gets English back; nothing is forced to Azerbaijani.

## Modules touched

`dashboard` (or a `toolface` feature over `PanelBackend`), `reporting` (`FindingBundle`), `app/cli` (`--json`,
`mcp`, `init`, `dev`), `build-logic` (distribution, Faza 12).

## Verification

- Done: `ProjectInitializerTest` (empty project; owner's `AGENTS.md` and `.gitignore` gain the fragment once and keep
  their text, a stale fragment is replaced in place, a third run writes nothing; `.env` kept, profile rewritten only
  with `--force`; detection from `.cursor` and `GEMINI.md`; `.mcp.json` keeps other servers and keys, Copilot's
  `servers` shape; a broken JSON file is left alone), `InitCommandTest` (no configuration loaded, `--dir`, unknown
  `--ai` refused).
- Done: `McpServerTest` (dashboard, on the demo backend over byte streams: handshake and protocol version choice,
  tool list with schemas and write markers, read tools' text and structured content, not-found as `isError`, write
  refusal without and success with `--allow-writes`, JSON-RPC error codes for bad JSON, unknown method, unknown tool,
  missing argument, wrong `jsonrpc`), `McpCommandTest` (app, production wiring: the owner's scenario file is listed
  through MCP; stdout carries protocol only), `--json` assertions in `DoctorCommandTest`, `InitCommandTest`,
  `TeardownCommandTest`.
- Planned: an MCP client reading `.mcp.json` runs `explore_site` → `get_findings` on the fake target end to end.

## Open items

- Decided 2026-09-26: a thin stdio JSON-RPC implementation, no SDK (the profile is small; the tools' contract is
  Pətək's own). Revisit only if a client needs resources, prompts or the streamable HTTP transport.
