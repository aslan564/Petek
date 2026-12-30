# R13 — Architecture and code quality enforced by the build, not by discipline

**Status:** Implemented (Faza 8) · **ADRs:** 0001 · **Rules:** `AGENTS.md`, `CONTRIBUTING.md`

## Requirement

The owner's words: "kod keyfiyyəti, arxitektura qorunmalıdır". Clean architecture, SOLID and the project's rules must
survive many contributors and many AI coding agents working in parallel: a violation must fail the build, not wait
for a reviewer to notice.

## Architecture

- **Module boundaries by the compiler.** Every feature is a Gradle module; a feature can only use what its
  `build.gradle.kts` declares (ADR-0001).
- **Layer rules by Konsist** (`e2e/src/test/kotlin/az/petek/architecture/ArchitectureTest.kt`, runs with `build`):
  layer architecture Domain ← Application ← Infrastructure; `domain` imports no framework (`io.ktor`,
  `com.microsoft.playwright`, `org.jetbrains.exposed`, `com.anthropic`, `com.github.ajalt`, `java.sql`, `org.slf4j`,
  `ch.qos.logback`) and no `application`/`infrastructure`; `application` never imports `infrastructure`;
  `infrastructure` imports only its own feature's `infrastructure`; nothing outside `app` imports `az.petek.app`;
  every layer package sits under its feature root. The e2e test task runs from the repository root so Konsist sees
  every module's production sources.
- **Compiler and style.** `allWarningsAsErrors`, progressive mode, `-Xjsr305=strict`; ktlint (official style, 140
  columns) via Spotless on Kotlin and Gradle scripts; the licence header on every source file (R14).
- **Code rules** (`CodeRulesTest`, beside the architecture test): mistakes a review found that have a shape a machine can
  see, such as blocking calls in use cases or ASCII-only word boundaries next to other letters.
- **Review before push** (`docs/CODE_REVIEW.md`, the owner's rule of 2026-12-30): three separate reviewers (architecture,
  correctness, security), findings proved by a failing test and fixed, then `scripts/gate.sh`; `.githooks/pre-push`,
  copied into the clone by `./gradlew build`, refuses code that did not pass. `scripts/test-gate.sh` tests all three.
- **Release guard** (`ReleaseGuardEndToEndTest`, part of `e2eTest`): a run without a scenario must leave the records of
  others as they were, find the planted defects it found before and raise no new false alarm.
- **Coverage.** Kover measures it per module and aggregated at the root; no threshold is set (owner, 2026-12-21).
- **Tests without mocks.** Fakes in `testFixtures` (`FakeBrowserSession`, `ScriptedLlmClient`, `InMemoryEvidence`,
  `FakeMailbox`, `FakeTargetOracle`, `FakeHarnessClock`) keep tests honest about ports.
- **CI.** `.github/workflows/build.yml` (the same `./gradlew build` on a clean runner, the npm launcher's tests, the
  platform bundle and the Docker image, plus the end-to-end job when asked) and `release.yml` run **only by hand**
  (`workflow_dispatch`), never on a push or a pull request: the owner decided on 2026-09-26 that Actions minutes are
  not spent automatically and that nothing is deployed before everything is finished. The gate on every commit is the
  local `./gradlew spotlessApply build`; the owner starts Build from the Actions tab when a clean-runner proof is
  wanted, and Release on `main` when a version is done.
- **Rules for agents.** `AGENTS.md` is the single page every AI coding agent reads first; it points to the plan, the
  architecture, the contract and the thirteen never-break rules.

## Verification

- The architecture test itself (9 rules: the layer rules, the composition root, the open core without a paid edition
  module, a core without HR concepts, three layers per feature) — green on every build.
- `./gradlew build` is the gate for every commit; CI repeats it only when the owner starts Build by hand.

## Open items

- The gate is local: nothing on the server refuses a merge of code that did not pass it.
