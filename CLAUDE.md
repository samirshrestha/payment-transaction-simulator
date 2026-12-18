\# Payment Transaction Simulator — Project Context



\## Scope

Simulates a payment transaction lifecycle (Terminal -> Host, with POS as an optional,

later-arriving trigger — Terminal also supports standalone operator-initiated transactions)

for demonstration purposes. Host-side logic implements the \*published\* ISO 8583/AS2805 standard (no

employer-proprietary logic). Crypto/key handling (DUKPT/MAC/PIN block) and EMV logic are

conceptual simulations for demonstration purposes — not production-grade or certified

implementations. POS-facing schema is an original design, not modeled on any real

POS-to-terminal protocol.



\## Stack

\- Host Simulator: pure Kotlin/JVM, runs as a TCP socket server (local or remote), one-way TLS

\- Terminal App: Android, Jetpack Compose (not Compose Multiplatform) + Coroutines/Flow,

&#x20; ViewModel/StateFlow, Hilt (DI), Navigation 3, Material 3. Split into 4 Gradle modules

&#x20; (\`:terminal:domain\`, \`:terminal:data\`, \`:terminal:ui\`, \`:terminal:app\`) — Host and POS stay

&#x20; single modules, this split is Terminal-specific. See \[ADR-0007](./docs/adr/0007-terminal-module-split.md).

\- Terminal <-> Host transport: persistent TCP socket, one-way TLS (Terminal validates Host's

&#x20; cert). Mutual TLS is a deferred stretch item, not core scope.

\- POS <-> Terminal transport: pluggable interface, socket/WiFi implementation built first

&#x20; (Serial is an optional stretch, see below), one-way TLS (Terminal as server, POS

&#x20; validates Terminal's cert). Mutual TLS is a deferred stretch item, not core scope. Serial via

&#x20; the usb-serial-for-android library (CDC/ACM support) is a legitimate OPTIONAL stretch, not

&#x20; core scope — the API itself is genuinely simple, but it needs real USB-to-serial hardware to

&#x20; test (unlike everything else in this project) and doesn't deepen the Compose/Coroutines gap

&#x20; that's the actual point of the Terminal App. Only build it if core scope is done with time to

&#x20; spare.

\- POS Simulator: thin Kotlin/JVM client, console/CLI for v1 (Compose Multiplatform GUI is a

&#x20; deferred stretch item, not core scope)



\## Workflow

\- Before implementing a new concept, briefly explain the underlying idea first, then implement.

\- Discipline for every feature: propose an approach -> let me question/challenge it ->

&#x20; create a dedicated branch (never commit directly to `main`) -> implement -> add solid

&#x20; test coverage -> manual testing -> check whether README, CONTEXT.md, or ADRs need

&#x20; updating for this change -> only then automate the PR step. Branch names follow the

&#x20; ticket, e.g. `10-host-retry-idempotency`, matching the PR-per-ticket pattern already in

&#x20; git history.

\- Pairing split (agreed after ticket #5): mechanical scaffolding (build config, directory setup,

&#x20; cert generation, boilerplate with no decisions in it) — agent does it outright, no discussion

&#x20; needed. Anything with an actual design decision (algorithms, wire-format/protocol logic,

&#x20; control flow, validation rules) — pair on it: agent explains the concept and proposes a

&#x20; signature/failing-test shape, human writes the implementation, agent reviews/tests before the

&#x20; next slice. One seam at a time, per the TDD discipline above.

\- Before opening a PR that touches `host/` or `terminal/`, run the `payment-reviewer` agent. Give

&#x20; it a diff file (`git diff main...HEAD`, written outside the repo) and the open issue numbers and titles.

&#x20; Check each finding before acting on it.

\- A test written to guard a race or a check must be seen to fail with the guard taken out.

\- If CodeRabbit hasn't reviewed an open PR automatically, request one by commenting

&#x20; `@coderabbitai full review` (or `@coderabbitai review` for an incremental pass). Use

&#x20; `@coderabbitai rate limit` before re-triggering when review capacity is uncertain.

\- After a significant milestone, ask whether any external reference documents should be updated.

\- Merging: a GitHub ruleset protects `main`. A change needs a pull request, passing `build` and

&#x20; `snyk` checks, and resolved review threads. A merge to `main` builds the Host artifact.

\- `./gradlew build` also runs ktlint and the module dependency check. `./gradlew ktlintFormat`

&#x20; fixes most style problems.

\- When agent output turns out to be wrong, record it in

&#x20; [docs/agent-failures.md](./docs/agent-failures.md), with the rule or check added to stop it

&#x20; happening again.

\- Before building on a hook's output, confirm it reaches its reader in the app being used.

\- Before adding a skill, read the installed ones. Write it only if it adds something they, this

&#x20; file and the docs don't already say.



\## Sequencing

Host Simulator first, then Terminal App (standalone/operator-initiated mode first,

POS integration after), then POS Simulator.



Architecture decisions (module boundaries, tech choices): see \[CONTEXT-MAP.md](./CONTEXT-MAP.md),

per-context \[CONTEXT.md](./host/CONTEXT.md) files, and \[docs/adr](./docs/adr) for the domain

model and decisions captured in the first grilling/domain-modeling session.



\## Agent skills



\### Issue tracker



Issues and specs live as GitHub issues in `samirshrestha/payment-transaction-simulator` (uses the `gh` CLI). See `docs/agents/issue-tracker.md`.



\### Triage labels



Default five canonical labels (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.



\### Domain docs



Multi-context — \[CONTEXT-MAP.md](./CONTEXT-MAP.md) plus one `CONTEXT.md` per context (`host/`, `terminal/`, `pos/`). See `docs/agents/domain.md`.

