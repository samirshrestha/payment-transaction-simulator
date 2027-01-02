# Payment Transaction Simulator

A simulated payment transaction lifecycle — **Terminal → Host**, with an optional **POS** as an upstream trigger — built to demonstrate payment-domain and Android/Kotlin engineering depth: ISO 8583/AS2805 message handling, a real terminal-side state machine (timeouts, reversals, offline approval), and Jetpack Compose/Coroutines architecture.

> **Scope note:** Host-side logic implements the *published* ISO 8583/AS2805 standard only — no employer-proprietary logic. Crypto/key handling (DUKPT/MAC/PIN block) and EMV logic are conceptual simulations for demonstration purposes, not production-grade or certified implementations. The POS-facing protocol is an original design, not modeled on any real POS-to-terminal protocol.

## Why this exists

This project reflects real experience with terminal-to-host payment integration (WiFi/socket transport, ISO 8583 messaging) rebuilt from scratch against the public standard, as a portfolio piece demonstrating both payments-domain knowledge and modern Android application architecture.

## Architecture

```mermaid
flowchart LR
    POS["POS\n(optional, thin CLI)"]
    Terminal["Terminal\n(Android, Jetpack Compose)"]
    Host["Host\n(Kotlin/JVM, TCP socket server)"]

    POS -- "Transaction Request /\nCancel Request" --> Terminal
    Terminal -- "Status stream" --> POS
    Terminal -- "ISO 8583/AS2805\nover TLS socket" --> Host
    Host -- "Response" --> Terminal
```

- **Host** is a single simulated endpoint (no separate Issuer/Acquirer split) that authorizes or declines transactions against a simulated in-memory Account store.
- **Terminal** is the center of the system: it can start a transaction standalone (operator-initiated, no POS required) or be triggered by POS, runs a full transaction state machine (card presentment → authorization → approve/decline, with automatic reversal on timeout and offline approval under a floor limit), and talks to Host over ISO 8583/AS2805.
- **POS** is optional and thin — it triggers or cancels a transaction and watches a simplified status stream, but Terminal works fully without it.

Full domain model and terminology: [`CONTEXT-MAP.md`](./CONTEXT-MAP.md) and the per-module `CONTEXT.md` files ([host](./host/CONTEXT.md), [terminal](./terminal/CONTEXT.md), [pos](./pos/CONTEXT.md)).

## Key design decisions

Captured as ADRs in [`docs/adr`](./docs/adr):

- [0001](./docs/adr/0001-simulated-account-store-for-host-decisioning.md) — Simulated account store for Host approve/decline decisioning
- [0002](./docs/adr/0002-terminal-standalone-before-pos-integration.md) — Terminal supports standalone operation; POS is optional
- [0003](./docs/adr/0003-pos-facing-status-vocabulary.md) — POS receives a streamed, collapsed status vocabulary
- [0004](./docs/adr/0004-floor-limit-offline-financial-advice.md) — Floor-limit offline approval with retried Advice/Reversal delivery
- [0005](./docs/adr/0005-terminal-host-transport.md) — Terminal↔Host transport: TCP socket, one-way TLS
- [0006](./docs/adr/0006-pos-terminal-transport-security.md) — POS↔Terminal transport security: one-way TLS, Terminal as server
- [0007](./docs/adr/0007-terminal-module-split.md) — Terminal splits into domain/data/ui/app Gradle modules
- [0008](./docs/adr/0008-terminal-navigation-3.md) — Terminal UI uses Navigation 3, not Navigation Compose

## Tech stack

| Module | Stack |
|---|---|
| Host Simulator | Pure Kotlin/JVM, TCP socket server, one-way TLS |
| Terminal App | Android, Jetpack Compose, Coroutines/Flow, ViewModel/StateFlow, Hilt, Navigation 3, Material 3 |
| POS Simulator | Thin Kotlin/JVM console/CLI client |

Single multi-module Gradle build. Host and POS are each one module (`:host`, `:pos`); Terminal splits into four (`:terminal:domain`, `:terminal:data`, `:terminal:ui`, `:terminal:app`) — a literal, browsable Clean Architecture layering, not just a described principle.

## Status

The Host simulator is built. The Terminal has its module structure and the core of its transaction engine, with no UI or real Host connection yet. Implementation is sequenced **Host → Terminal (standalone mode first, POS integration after) → POS Simulator**, per [`CLAUDE.md`](./CLAUDE.md). Build/run instructions will be added here as each module lands.

### Running the Host simulator

```bash
./gradlew host:run
```

Starts a standalone TCP socket server on port `8583`, terminating one-way TLS with a self-signed dev certificate (checked into the repo at `host/src/main/resources/tls/host-keystore.p12`, password `changeit`) — see [ADR-0005](./docs/adr/0005-terminal-host-transport.md). This cert is for local dev only; it's not a real trust chain and shouldn't be treated as one.

Real Account-based decisioning (per [ADR-0001](./docs/adr/0001-simulated-account-store-for-host-decisioning.md)) is wired into the running server for Authorization, Financial (online and offline-approved Financial Advice, per [ADR-0004](./docs/adr/0004-floor-limit-offline-financial-advice.md)), and Reversal, backed by an in-memory Account store seeded with two demo Accounts:

| PAN | Balance | Limit |
|---|---|---|
| `4111111111111111` | $1,000.00 | $500.00 |
| `5500000000000004` | $5.00 | $5.00 |

Amounts on the wire (DE4) are minor units (cents). The first Account has enough balance/limit to approve typical test transactions; the second is intentionally thin, to demonstrate an Insufficient Funds decline. Any PAN not in this list declines as Invalid Account. See [`host/CONTEXT.md`](./host/CONTEXT.md#account).

#### Manual test client

With the Host server running, exercise it interactively from a second terminal without needing the Terminal app:

```bash
./gradlew host:manualTestClient
```

This opens a single TLS connection (same dev cert, held open for the whole session) and reads repeated commands from stdin:

```text
> FINANCIAL 4111111111111111 10000 1
Sending with TIME=0102153045
APPROVED
> FINANCIAL 5500000000000004 1000 2
Sending with TIME=0102153112
DECLINED (INSUFFICIENT_FUNDS)
> quit
```

Command shape: `TYPE PAN AMOUNT STAN [ADVICE] [REPEAT] [TIME=MMDDhhmmss]` — `TYPE` is `AUTHORIZATION`, `FINANCIAL`, or `REVERSAL`; `AMOUNT` is in cents; `ADVICE` and `REPEAT` send a Financial Advice and/or a repeated Reversal/Advice; `TIME` is when the message was first sent, in UTC, and defaults to now. To send a retry, copy the `TIME` printed for its first attempt. The options can go in any order; [`host/CONTEXT.md`](./host/CONTEXT.md) explains what they mean. Type `quit` to exit. It calls `RequestCodec`/`ResponseCodec` directly, so it can't drift from the real wire format.

### Building and testing the Terminal

The full build (`./gradlew build`) includes Android modules, so it needs the Android SDK: set `ANDROID_HOME`, or `sdk.dir` in `local.properties`.

The transaction engine is pure Kotlin and can be tested on its own, without a device:

```bash
./gradlew :terminal:domain:test
```

Its tests include [Lincheck](https://github.com/JetBrains/lincheck) model checks for races between operator commands.

To install the app (currently an empty shell) on a running emulator or device:

```bash
./gradlew :terminal:app:installDebug
```

## Agent workflow

Parts of this project are written with a coding agent. Its changes go through the same gates as anyone else's.

- **CI on every pull request:** `./gradlew build` runs the tests, [ktlint](https://github.com/pinterest/ktlint) and a check that module dependencies follow [ADR-0007](./docs/adr/0007-terminal-module-split.md). Snyk scans dependencies when a `SNYK_TOKEN` secret is available. Without one, as on a pull request from a fork, the `snyk` check passes without scanning.
- **Branch ruleset:** `main` takes changes only through a pull request with passing checks and resolved review threads.
- **Project instructions:** [`CLAUDE.md`](./CLAUDE.md) sets the workflow, including which code is written in pairs.
- **Failure log:** [`docs/agent-failures.md`](./docs/agent-failures.md) records what the agent got wrong and what was added in response.
- **Hooks:** scripts that Claude Code runs itself, listed below.
- **Reviewer:** a subagent that checks a change against the payment rules, described below.

### Reviewer

[`payment-reviewer`](./.claude/agents/payment-reviewer.md) reads a diff with none of the context of whoever wrote it, and looks for broken payment rules: a request leaving after a cancel, a transaction with no way out, a Reversal or Advice applied twice. It takes its rules from the `CONTEXT.md` files and ADRs, can only read, and reports each finding as a case that goes wrong. [`CLAUDE.md`](./CLAUDE.md) asks for it before a pull request that touches `host/` or `terminal/`. Nothing enforces that, and its findings need checking like any other review.

### Hooks

Registered in [`.claude/settings.json`](./.claude/settings.json), with the scripts in [`.claude/hooks`](./.claude/hooks):

| When | What happens |
|---|---|
| Before the agent edits a file | Edits to `build/` output, the Gradle wrapper and the dev TLS keystore are refused. Edits under `.claude/` need your approval. |
| After the agent edits a Kotlin file | ktlint checks that file and sends any violations back to the agent. |

The hooks need Python 3.10 or later on `PATH` as `python`, and Java from `JAVA_HOME` or `PATH`. Without Python they don't run, so the protection is gone too. They see only the agent's edit tools, not your typing or shell commands, so CI is still the real gate. To test the hooks themselves:

```bash
python -m unittest discover -s .claude/hooks
```

### Skills

The workflow uses [Matt Pocock's skills](https://github.com/mattpocock/skills) (MIT), such as `/implement`, `/tdd` and `/code-review`. They aren't copied into this repo: [`.claude/settings.json`](./.claude/settings.json) declares the plugin, which applies once you trust the folder in Claude Code. If the skills don't appear, install them by hand:

```bash
claude plugin marketplace add mattpocock/skills
claude plugin install mattpocock-skills@mattpocock
```

### Style checks

To check style, or to fix most problems automatically:

```bash
./gradlew ktlintCheck
./gradlew ktlintFormat
```

Android Studio's Reformat Code (Ctrl+Alt+L) follows the same style, through [`.editorconfig`](./.editorconfig).

## Tracking

Work is tracked as [GitHub Issues](https://github.com/samirshrestha/payment-transaction-simulator/issues) and on the [Project board](https://github.com/users/samirshrestha/projects/1).

## License

[MIT](./LICENSE)
