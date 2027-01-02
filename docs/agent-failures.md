# Agent failures

Where a coding agent got something wrong, what was added to stop it happening again, and whether
that worked. Newest first. A rule stays "not yet tested" until a later change would have hit the
same problem.

## Template

- **What went wrong:**
- **Who caught it:**
- **Guardrail added:**
- **Did it work:**

## 2027-01-03: presented a design choice as a rule of the standard

- **What went wrong:** while pairing on [#56](https://github.com/samirshrestha/payment-transaction-simulator/issues/56),
  the agent said a retry's transmission time (DE 7) must not change, as if ISO 8583 required it. One
  published spec does; others define the field in a way that allows a new time per attempt.
- **Who caught it:** the repository owner, by asking whether it was a standard.
- **Guardrail added:** `host/CONTEXT.md` records it as this project's choice, with the reason.
- **Did it work:** not yet tested.

## 2027-01-03: a test value that didn't test the check it was for

- **What went wrong:** for #56 the agent chose `0102243045` to show that hour 24 is refused. The date
  parser refuses that value in any mode, so the test passed without the strict mode it was meant to guard.
- **Who caught it:** the agent, running the parser in both modes before explaining the next step.
- **Guardrail added:** the value is now `0102240000`, and both tests were seen to fail with strict mode
  removed. The rule to do this is already in `CLAUDE.md`.
- **Did it work:** yes, for this check.

## 2027-01-01: checked a step with only one test class

- **What went wrong:** while pairing on [#14](https://github.com/samirshrestha/payment-transaction-simulator/issues/14),
  the agent tried a step, and asked for it to be checked, with `TransactionEngineTest` only. The new
  Host Timeout had broken a Lincheck test in another class: Lincheck took the timer's thread for a hang.
- **Who caught it:** the agent, running the whole module before proposing the commit.
- **Guardrail added:** none in the project. For the rest of #14, the check before each commit ran the
  whole module.
- **Did it work:** not yet tested.

## 2026-12-24: gave a check command that did not exist

- **What went wrong:** while pairing on [#12](https://github.com/samirshrestha/payment-transaction-simulator/issues/12),
  the agent asked for `./gradlew :terminal:domain:ktlintCheck` without having run it. `ktlintCheck`
  is only a task of the root project.
- **Who caught it:** the repository owner, by asking whether ktlint was set up.
- **Guardrail added:** none yet. The agent ran each later check before asking for it, which nothing
  enforces.
- **Did it work:** not yet tested.

## 2026-12-19: the reviewer was told to file away new bugs as known gaps

- **What went wrong:** the agent told the `payment-reviewer` subagent to list anything covered by an
  open issue as a known gap. A change that broke something an issue already mentioned could then pass
  with no findings.
- **Who caught it:** CodeRabbit, reviewing [PR 49](https://github.com/samirshrestha/payment-transaction-simulator/pull/49).
- **Guardrail added:** open issues only excuse gaps that were there before. Anything the change
  introduces or makes worse is a finding.
- **Did it work:** not yet tested.

## 2026-12-19: a test passes with the race it guards against put back

- **What went wrong:** in an agent-assisted change ([PR 44](https://github.com/samirshrestha/payment-transaction-simulator/pull/44)),
  the test `a second reset never overwrites the next transaction` still passes when `reset()` is
  made non-atomic again.
- **Who caught it:** bugs planted to try out the reviewer subagent. The other concurrency test did
  fail with its race planted.
- **Guardrail added:** a rule in `CLAUDE.md`: see a test for a race or check fail with the guard
  taken out. The test itself is tracked in
  [#48](https://github.com/samirshrestha/payment-transaction-simulator/issues/48).
- **Did it work:** yes, on 2026-12-26. A new Lincheck test for cancel racing the send still passed
  with its check removed, so it was not added. A single-threaded test covers that check. On 2027-01-01
  the `reset()` test itself was reworked in #14, and seen to fail with the race put back.

## 2026-12-19: the new reviewer missed the bug it was written for

- **What went wrong:** run on the code from before the fix for the cancelled card read (see
  2026-12-16), the first version of the `payment-reviewer` subagent reported no problem there.
  In another run it said an existing test should fail when it passes; it can't run tests.
- **Who caught it:** the agent, comparing the reports with the known bug and a test run.
- **Guardrail added:** the reviewer is told not to assume called code honours cancellation, and
  `CLAUDE.md` says to check each finding.
- **Did it work:** it then found the bug in three runs out of three. That shows it follows the rule,
  not that it would find a new bug of this kind.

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
