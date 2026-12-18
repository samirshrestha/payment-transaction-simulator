# Agent failures

Where a coding agent got something wrong, what was added to stop it happening again, and whether
that worked. Newest first. A rule stays "not yet tested" until a later change would have hit the
same problem.

## Template

- **What went wrong:**
- **Who caught it:**
- **Guardrail added:**
- **Did it work:**

## 2026-12-19: built a test report that nobody could see

- **What went wrong:** the agent built a hook that ran tests at the end of a turn and reported to
  the user only, without first checking that the desktop app shows hook messages. It showed neither
  a `systemMessage` nor a non-blocking hook error.
- **Who caught it:** the repository owner, who never saw a result.
- **Guardrail added:** the hook was removed, and a rule in `CLAUDE.md`: confirm a hook's output
  reaches its reader before building on it.
- **Did it work:** not yet tested.

## 2026-12-19: hooks passed their tests but mishandled the unhappy paths

- **What went wrong:** in the agent's hooks, editing a manifest or resource queued no tests, an
  interrupted or over-long test run lost the queue, an unreadable build script crashed the run, and
  a module that only mentioned `com.android` got the Android test task. All 15 tests passed, because
  they covered only the cases the agent had designed for.
- **Who caught it:** CodeRabbit, reviewing [PR 46](https://github.com/samirshrestha/payment-transaction-simulator/pull/46).
  While fixing these, the agent also measured that a timeout on Windows did not end a run whose
  output went to a pipe.
- **Guardrail added:** a test for each case. For the reviewer subagent's checklist: ask what happens
  when each step fails, times out or is cut off.
- **Did it work:** the tests covered these cases until the test hook was removed (see above). The
  checklist item is not yet tested.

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
