## Purpose

Add two opt-in Java drivers for comparing solver changes against a baseline with the same test code and JVM settings. Neither driver runs as part of the ordinary JUnit suite.

* `RachfordRiceBenchmark` varies binary and ternary inputs across 16 mixtures and alternates pressure in an SRK TP flash. Pass `ternary-first` after the CSV path to reverse the order of the split cases.
* `SimulationProfileBenchmark` records elapsed time, thread CPU and allocation, GC counts, available iteration counts and checksums. It covers polynomial solves, phase composition, methane near its critical point, mixed and CO₂-rich fluids, brine, PH recovery, a locked adjuster and two recycle loops.

## Reproduction

Run each main class from the test classpath in `neqsim.thermodynamicoperations.flashops` with an output CSV path. Use a fresh JVM per run with `-Xms128m -Xmx512m -XX:ActiveProcessorCount=4`. Alternate which revision runs first and compare the median batch time within each JVM. Use the same benchmark classes for both revisions.

The recycle fixture requests a tighter flow tolerance to check mass closure within 0.5 kg/h per train. No production code, default tolerances or CI timing assertions change.

## Verification

Both main classes ran on `c7d150ab67` with and without the four candidate fixes, using the same compiled benchmark classes and Java 18.0.2. Both variants completed the pressure changes, PH recovery and two-recycle closure checks.

The focused Maven run on this branch passed 20 tests with no failures, errors or skips.

```sh
./mvnw -B -ntp -Djacoco.skip=true "-Dtest=RachfordRiceTest,TPFlashTest,PHFlashTest" test
```

The full profile produced 65 measured rows per revision. The split driver produced 21 rows per revision. Interpretation and invocation are documented in the driver JavaDoc and here. No public API documentation changes are needed.

Spotless and Checkstyle passed on the changed Java files. The full suite, Java 8 runtime, PMD and SpotBugs remain for CI.

[AI-Assisted] This draft targets `master` at `c7d150ab67`. Domain review is pending.
