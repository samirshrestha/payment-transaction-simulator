# Terminal

Simulates the payment terminal device: starts transactions (either standalone, operator-initiated, or relayed from POS), presents them to Host as ISO 8583/AS2805 messages over a TLS-secured TCP socket, and simulates the card-present flow (EMV) in between. Runs as an Android app (physical device or emulator). Acts as a TLS server for POS (POS connects into Terminal) and as a TLS client to Host (Terminal connects into Host) — one-way TLS in both directions.

## Language

**Transaction Origin**:
A transaction can start two ways: **standalone** (Terminal operator enters amount + Authorization/Financial directly on-device) or **POS-initiated** (POS sends the request, specifying the type). Both feed the same internal transaction flow — POS is an optional, alternate trigger source, not a separate code path. See [ADR-0002](../docs/adr/0002-terminal-standalone-before-pos-integration.md).
_Avoid_: assuming POS is required to operate Terminal

**EMV depth (v1 scope)**:
Shallow EMV shape — conceptual steps (application/AID selection, a fake cryptogram, contactless vs. contact distinction) are simulated to exercise the state machine and vocabulary, but with no real cryptographic correctness and no kernel-level decision logic (offline/online auth, CVM selection). Deep EMV shape is a deferred stretch/learning exercise, not core v1 scope.

**Host Timeout**:
The window Terminal waits for a response to an Authorization or Financial request before treating it as failed and automatically firing a Reversal (targeting the STAN it just sent). Hardcoded at 10 seconds for v1 — a demo-friendly value, not a real-world one, and not configurable. This is the primary trigger that exercises Reversal end-to-end. A send that fails after the request may have reached Host, such as a dropped link, is treated the same way but reversed at once, without waiting out the 10 seconds.

**Floor Limit**:
A hardcoded $50 AUD threshold, Financial only. A Financial transaction under the Floor Limit is approved offline — a single amount comparison, not a kernel/cryptographic decision — bypassing `Authorizing` entirely. Deliberately narrow: does not apply to Authorization, and is not a step toward deep EMV decision logic. See [ADR-0004](../docs/adr/0004-floor-limit-offline-financial-advice.md).

**Financial Advice**:
What Terminal sends Host after an offline-approved Financial (fire-and-forget, distinct from the online Financial request/response pair). Host cannot decline it — the transaction already happened at the point of sale. The transaction stays `Approved` regardless of whether the Advice send succeeds; a failed Advice is a logged reconciliation gap, not a state-machine outcome.
_Avoid_: treating Advice like a request that could be declined

## Transaction Lifecycle (v1 scope)

```
Idle → CardReading → CardPresented → Authorizing → Approved
          ↓               ↓  ↓            ↓ (declined)
      Cancelled     Cancelled  (Financial, amount < Floor Limit)
                                  ↓                Declined
                          send Financial Advice*
                                  ↓
                              Approved

                                          Authorizing, no response within Host Timeout
                                                          ↓
                                                      Reversing* → Reversed
                                          ↓ (couldn't send at all)      ↓ (retries exhausted)
                                    ConnectionFailed              ReversalFailed

  * Reversal and Financial Advice retry: 3 attempts, fixed 5s interval, same STAN
    with the MTI repeat indicator flipped — see Retry & Idempotency below.
```

A card that can't be read leaves the transaction open until someone decides:

```
CardReading → CardReadFailed → CardReading   (retry)
                    ↓
                Cancelled                    (cancel)
```

- **Idle**: no transaction in progress, waiting for a Transaction Origin — either the operator starting one on-device (standalone) or POS sending a request.
- **CardReading**: shallow-EMV card flow in progress (application/AID selection, cryptogram stand-in being generated).
- **CardReadFailed**: the card couldn't be read, or gave no usable PAN. The transaction is still open and keeps its amount and type: it can be retried (no retry limit) or cancelled. Nothing has been sent to Host.
- **CardPresented**: PAN/expiry + cryptogram stand-in ready. Branches here: Financial under the Floor Limit goes offline (sends a Financial Advice, then straight to `Approved`); everything else proceeds to `Authorizing`.
- **Cancelled**: aborted before `Authorizing` (or before the offline branch fires) — triggerable both by the Terminal operator (device-side UI) and by POS (a cancel message over the POS↔Terminal protocol). Not reachable once a request has been sent to Host — a transaction in flight cannot be cancelled, only reversed. Also where a transaction ends if the card read is interrupted or fails unexpectedly, since nothing has left the terminal.
- **Authorizing**: request being sent to Host, or sent and awaiting response. Entered just before the send, so it can no longer be cancelled. Host Timeout (10s) applies here. From here the transaction runs to its real outcome even if whatever started it stops waiting, such as a closed screen. Not entered at all for an offline-approved Financial.
- **Approved** / **Declined**: terminal states reflecting Host's response (online) or an offline approval under the Floor Limit.
- **ConnectionFailed**: the *initial* request to Host could not be sent at all (no network/socket refused) — distinct from a timeout, where the request *was* sent but no response came back. One-shot, no retry — the customer is standing there waiting, so Terminal fails fast rather than retrying. Only used when Host certainly can't have received the request: if there is any doubt, such as a link that dropped partway, it counts as sent, because Host may have acted on it.
- **Reversing**: the request may have reached Host but no answer came back (Host Timeout, or the link dropped); Terminal is sending/awaiting the Reversal, retrying as needed.
- **Reversed**: Reversal acknowledged by Host.
- **ReversalFailed**: all Reversal attempts exhausted without an acknowledgement, so whether Host undid the request is unknown. Terminal state; may need manual/operator follow-up (out of scope to resolve automatically in v1).

All of `Cancelled`, `ConnectionFailed`, `Approved`, `Declined`, `Reversed`, `ReversalFailed` are terminal — Terminal relays the result to POS and returns to `Idle` for the next transaction.

**Returning to Idle** is an explicit reset (the operator's Done button, or an auto-dismiss timer) and only works from a terminal state. It never abandons an open transaction, including one in `CardReadFailed`.

**One transaction at a time**: a new one is accepted only from `Idle`, otherwise the caller is told Terminal is busy. An amount outside 1 to 999,999,999,999 cents (the 12 digits of ISO 8583 field 4) is refused before the card is read.

## Retry & Idempotency (v1 scope)

The *initial* transaction request (the one that can hit `ConnectionFailed`) is one-shot — no retry. **Reversal and Financial Advice retry: 3 attempts, fixed 5s interval** — both represent something that already happened and needs to eventually reach Host, unlike the initial request where a customer is actively waiting.

The interval runs from the start of one attempt to the start of the next, and is also how long each attempt has to be acknowledged. An attempt that fails early waits out its interval, except the last. An unanswered Reversal therefore ends in `ReversalFailed` 15 seconds after `Reversing` begins.

Retries reuse the **same STAN** and the **same send time** (DE 7) as the original attempt (never generate new ones) and set ISO 8583's standard MTI repeat indicator (the origin digit — odd value = repeat) rather than inventing a custom retry field. Host uses STAN + repeat flag to recognize a retry of something it may have already processed and responds idempotently (re-acknowledges without re-applying the Account change). See [ADR-0004](../docs/adr/0004-floor-limit-offline-financial-advice.md).

The send time is taken just before a message first goes out, not when the transaction starts. A Reversal shares the STAN of the request it undoes but has its own send time.

**Future idea (not v1 scope):** network fallback for the Terminal↔Host link — if WiFi is down, fall back to a SIM/cellular connection. Would build on the transport already being pluggable; not designed yet.

**Future idea (not v1 scope):** mutual TLS for Terminal↔Host (Terminal also presents a client certificate). v1 is one-way TLS only — see [ADR-0005](../docs/adr/0005-terminal-host-transport.md).

**Future idea (not v1 scope):** mutual TLS for POS↔Terminal (POS also presents a client certificate). v1 is one-way TLS, Terminal as server — see [ADR-0006](../docs/adr/0006-pos-terminal-transport-security.md).

**Future idea (not v1 scope):** a Store backend — a third actor beyond Host and POS, loosely modeled on the role Google Play plays for a real Android terminal — that Terminal authenticates to (OAuth client-credentials or device-authorization grant, since Terminal is a machine, not a human logging in) and pulls remote config from (e.g. Host endpoint, feature flags, trust anchors). v1's Terminal↔Host and POS↔Terminal links are both TLS-secured sockets with no token exchange, so this would be the first place OAuth shows up in the project. Not designed yet — would need its own CONTEXT.md if it goes beyond a stub.

## Module Structure

`:terminal` splits into four Gradle modules: `:terminal:domain` (pure Kotlin/JVM — the engine, `TerminalState`, the `HostClient`/`CardReader`/`PosGateway` interfaces, retry/idempotency logic), `:terminal:data` (concrete implementations of those interfaces), `:terminal:ui` (Compose screens, ViewModel), `:terminal:app` (thin Android shell — DI wiring, `MainActivity`, manifest). Scoped to Terminal only — Host and POS stay single modules, since neither has the same layering to make literal. See [ADR-0007](../docs/adr/0007-terminal-module-split.md).
