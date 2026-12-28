# @aslanovaslan/petek (launcher)

The npm launcher of [Pətək](https://github.com/aslan564/Petek), the multi-agent AI test platform: many AI tester
agents test a web application at once, each in its own browser session, and report with evidence.

```bash
npx @aslanovaslan/petek init --target https://staging.example.com   # .env, .petek/, skill pack and MCP entry for your AI agent
npx @aslanovaslan/petek doctor                                         # target policy, target, Chromium, inbox, test API, AI provider
npx @aslanovaslan/petek panel                                          # the web panel at http://127.0.0.1:7070
```

Or install it once with `npm install -g @aslanovaslan/petek` and run `petek …`. The package is scoped (`@aslanovaslan/`)
because npm refused the bare name `petek` as too close to another package; the command it installs is still `petek`.

The package needs to be on npm. A release starts Actions → Publish npm launcher (`npm-publish.yml`), which publishes it
with npm trusted publishing (no token); if a version's package did not go out, run that workflow by hand (branch
`main`, the version).
Until then, from a checkout: `cd launcher && npm install -g .`. A release bundle does not need this package.

The first run downloads the release bundle for this machine (Linux x64/arm64, macOS Apple silicon, Windows x64;
each carries its own Java runtime, so no JDK is needed) into `~/.petek/versions/<version>`, checks its SHA-256
against the release's `SHA256SUMS`, and every run after that starts it directly. The launcher itself has no
dependencies. Chromium is downloaded by Playwright on first use. You need an AI, any one: an AI command-line tool you
are logged in to, or an API key for any OpenAI-compatible service (see `.env.example`).

**Before you write a scenario**, read `.petek/TESTING.md`, which `petek init` puts in your project (Azerbaijani:
`.petek/TESTING.az.md`): how to test fast and reliably with many testers, and the mistakes to avoid. Online:
[docs/TESTER_GUIDE.md](https://github.com/aslan564/Petek/blob/main/docs/TESTER_GUIDE.md).

| Variable | Meaning |
|---|---|
| `PETEK_VERSION` | run another release than the launcher's own version |
| `PETEK_DOWNLOAD_BASE` | a mirror of the release assets (`<base>/petek-<version>-<platform>.tar.gz` and `<base>/SHA256SUMS`) |
| `PETEK_HOME` | where versions live (default `~/.petek`) |

Intel Macs: no bundle is built yet; download `petek-<version>-any-jdk25.zip` from the releases page (needs JDK 25).

Licence: Apache License 2.0 (see `LICENSE`). Documentation, configuration
keys and the target contract: the [repository](https://github.com/aslan564/Petek).
