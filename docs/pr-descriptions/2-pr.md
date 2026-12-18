## Problem

The quadratic Newton update divides by curvature when solving a linear polynomial. Starting either solver at an exact repeated root can also produce a zero-over-zero step. These cases produce NaN even though the expected roots are finite.

## Change

Use the first-order update for zero curvature with nonzero slope. Recognize exact stationary roots and reuse the residual and derivative evaluations in each iteration. Preserve the quadratic branch selection for distinct roots. An early return on every zero residual would select the wrong branch in a Peng–Robinson acentric-factor inversion.

Tests cover linear, repeated and cubic roots plus four Peng–Robinson round trips. The math guide records the remaining limitation at stationary points with a nonzero residual.

## Verification

The linear case and both stationary-root cases fail with NaN on `c7d150ab67`. All five `NewtonRhapsonTest` cases pass on this branch, including the Peng–Robinson caller.

The focused Maven run on this branch passed 17 tests with no failures, errors or skips.

```sh
./mvnw -B -ntp -Djacoco.skip=true "-Dtest=NewtonRhapsonTest,SysNewtonRhapsonLinearSolveTest,SysNewtonRhapsonPHflashTest,AttractiveTermSrkParameterTest" test
```

A separate Java 18 microbenchmark with all four candidate changes exercised a monotone cubic at eight initial guesses. Median time fell from 2.954 µs to 0.704 µs across eight fresh JVM pairs. The revised case won all eight, with 77.29% median paired time saved. This measurement is specific to this polynomial and starting points.

Spotless and Checkstyle passed on the changed Java files. The full suite, Java 8 runtime, PMD and SpotBugs remain for CI.

[AI-Assisted] This draft targets `master` at `c7d150ab67`. Domain review is pending.
