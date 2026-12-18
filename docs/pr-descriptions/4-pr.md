## Problem

For a flowing methane/ethane gas with feed rates of 3 and 2 mol/s, the methane entry from `getComposition("molespersec")` is a mass fraction near 0.445. For a pure 5 mol/s stream, `volumefraction` gives 0.2.

## Change

* Return each component's molar amount in the phase for `molespersec`.
* Compute each component's volume contribution as its phase amount times its partial molar volume divided by the phase volume.

The tests cover tenfold feed scaling, pure-component closure and two-phase reconstruction. Volume contributions require a model with initialized partial molar volumes.

## Compatibility

The public signatures are unchanged. Callers depending on the former mass fractions should request `wtfraction`. Callers that compensated for the prior volume calculation should remove that extra scaling. The component guide documents both options.

## Verification

All four `PhaseCompositionBasisTest` checks fail on `c7d150ab67`. This branch restores the 3 and 2 mol/s rates, pure-component volume fraction of 1, and invariance of volume fractions under tenfold scaling.

The focused Maven run on this branch passed 20 tests with no failures, errors or skips.

```sh
./mvnw -B -ntp -Djacoco.skip=true "-Dtest=PhaseCompositionBasisTest,RateUnitTest,SystemThermoFlowRateUnitTest,SystemPrEosvolcorThermodynamicConsistencyTest#testMixtureThermodynamicConsistency,ElectrolyteCPAFinalVolumeDerivativeTest#initializedFlashSatisfiesGibbsDuhem" test
```

The focused selection also covers rate units, volume-corrected Peng–Robinson consistency and the electrolyte Gibbs–Duhem identity. Legacy gallon conversions are outside this change.

Spotless and Checkstyle passed on the changed Java files. The full suite, Java 8 runtime, PMD and SpotBugs remain for CI.

[AI-Assisted] This draft targets `master` at `c7d150ab67`. Domain review is pending.
