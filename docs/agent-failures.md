# Agent failures

Where a coding agent got something wrong, what was added to stop it happening again, and whether
that worked. Newest first. A rule stays "not yet tested" until a later change would have hit the
same problem.

## Template

- **What went wrong:**
- **Who caught it:**
- **Guardrail added:**
- **Did it work:**

## 2026-12-19: documentation overstated what CI checks

- **What went wrong:** the agent wrote in the README that Snyk scans dependencies. The workflow
  skips the scan, and still passes, when `SNYK_TOKEN` is not available.
- **Who caught it:** CodeRabbit, reviewing [PR 45](https://github.com/samirshrestha/payment-transaction-simulator/pull/45).
- **Guardrail added:** none yet. Checking documented claims against the config they describe is a
  candidate for the reviewer subagent's checklist.
- **Did it work:** not yet tested.

## 2026-12-18: proposed a skill that repeated an existing one

- **What went wrong:** the agent suggested writing a "ship a ticket" skill without first reading
  the installed `/implement` skill, which already covers most of it.
- **Who caught it:** the repository owner, by asking how the new skills would differ.
- **Guardrail added:** a rule in `CLAUDE.md`: read the installed skills before adding one.
- **Did it work:** not yet tested.

## 2026-12-16: a cancelled card read could still reach Host

- **What went wrong:** in an agent-assisted change ([PR 44](https://github.com/samirshrestha/payment-transaction-simulator/pull/44)),
  a card reader that ignored cancellation and returned normally let the transaction carry on and be
  sent to Host.
- **Who caught it:** CodeRabbit, in review.
- **Guardrail added:** the engine checks for cancellation right after the card read, with a test for
  a reader that swallows it (commit `01d6027`). The wider rule, to check for cancellation before
  anything that leaves the terminal, is not yet enforced anywhere.
- **Did it work:** the test covers this case. The wider rule is not yet tested.
