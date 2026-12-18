## Problem

Hybrid and progress-reporting runs can skip a locked adjuster during execution and still query its convergence. In a heater fixture, each run queried the locked adjuster 100 times.

## Change

Apply the same eligibility check as sequential execution before asking an adjuster whether it has converged. Preserve convergence checks for active adjusters and leave recycle thresholds unchanged.

The tests count calls in both execution modes, check an active control, and verify the outlet temperature and feed flow. The process guide documents how a locked adjuster affects the run.

## Verification

Both new locked-adjuster checks fail on unchanged `master` at `c7d150ab67` with 100 calls where zero are expected. On this branch, both counts are zero. Active adjusters still participate.

The focused Maven run on this branch passed 18 tests with no failures, errors or skips.

```sh
./mvnw -B -ntp -Djacoco.skip=true "-Dtest=ProcessSystemBypassAdjusterTest,ProcessSystemBypassRecycleTest,PostRecycleDeferralTest,RecycleAcceptedStateReuseTest,CalculatorRecycleHybridExecutionTest,ProcessSystemParallelCloneTest" test
```

A separate run with the four candidate fixes together retained the same 320 K heater result. The call-count assertions are the regression criterion. Timing is machine dependent.

Spotless and Checkstyle passed on the changed Java files. The full suite, Java 8 runtime, PMD and SpotBugs remain for CI.

[AI-Assisted] This draft targets `master` at `c7d150ab67`. Domain review is pending.
