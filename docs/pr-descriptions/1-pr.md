## Problem

When equilibrium ratios are close to one, a small residual can hide a large error in vapor fraction. Two analytical cases returned 0.5 instead of 0.25 and 1/3. A separate failure occurs when the reciprocal of a volatile neutral component's K value falls below the ionic cutoff. A reused solver can also return a single-phase limit while its getter retains the previous split.

## Change

* Solve directly when exactly two eligible terms remain on opposite sides of unity. Use a compensated sum for the numerator and retain the configured phase limits.
* Classify ions before taking reciprocals. Compute reciprocal values locally so the caller's array stays unchanged.
* Refresh both stored fractions for single-phase results in the Nielsen and Michelsen array solvers.

The tests cover 256 seeded tie lines, 8,064 near-unity cases across both component orders, the lever rule, input ownership, a neutral component with K = 1e40, and TP to PH recovery with changing pressure. The updated TP flash guide derives the formula. Solver tolerances are unchanged.

## Verification

Nine of the twelve tests in `RachfordRiceTest` and `PhaseSplitConservationTest` fail against unchanged `c7d150ab67` with the expanded test code. All twelve pass here. The upstream removal of a duplicate test is preserved.

The focused Maven run on this branch passed 50 tests with no failures, errors or skips.

```sh
./mvnw -B -ntp -Djacoco.skip=true "-Dtest=RachfordRiceTest,PhaseSplitConservationTest,TPflashLargeVolatilityHydrocarbonConsistencyTest,TPflashIonicGasAqueousConsistencyTest,TPFlashTest,PHFlashTest,TPflashHydrogenLiteratureConsistencyTest,Co2RichAssociatedGasConsistencyTest,TPflashNearCricondenbarConsistencyTest" test
```

On Windows with Java 18, a separate two-feed microbenchmark using the four candidate changes reduced the median binary split time from 139.52 ns to 18.92 ns. It won all eight alternating JVM pairs, with 86.98% median paired time saved. Allocation went from 16 bytes per call to zero. The ternary case showed no consistent speedup. A complete TP flash was essentially unchanged in a single control pair. These timings apply to the tested inputs.

Spotless and Checkstyle passed on the changed Java files. The full suite, Java 8 runtime, PMD and SpotBugs remain for CI.

[AI-Assisted] This draft targets `master` at `c7d150ab67`. Domain review is pending.
