## Summary

<!-- What changes and why, in the reader's terms. Link the plan phase (docs/PLAN.md Faza N) if any. -->

## Requirements touched

<!-- docs/requirements/R.. documents this change implements or affects; update them in the same PR. -->

## Architecture

- [ ] No layer rule broken (Konsist passes); new ports live in `domain`, wiring only in `app/`
- [ ] No new library, or the owner approved it (AGENTS.md rule 11) and the version catalog is updated
- [ ] ADR written or amended if a decision changed (`docs/adr/`)

## Verification

- [ ] `scripts/gate.sh check` passes on the last commit (build, lint, architecture and code rules, unit and end-to-end tests)
- [ ] New behaviour has tests (fakes from `testFixtures`, no mocking library)

## Review

<!-- docs/CODE_REVIEW.md: the record given to `scripts/gate.sh review`. "No findings" is written out too. -->

Reviewer A (architecture and design):
Reviewer B (correctness and tests):
Reviewer C (security and target safety):

| Finding | Severity | Reviewer | Outcome |
|---|---|---|---|

## Documentation

- [ ] `README.md` / `README.az.md`, `docs/ARCHITECTURE.md`, scenarios and the requirement document updated where the
      schema, a boundary or a user-visible behaviour changed

## Security

- [ ] No secret in code, logs, evidence or prompts; target policy and `is_test` guards untouched or strengthened
