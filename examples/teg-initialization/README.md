# Four TEG layouts for measuring recycle performance

These are **benchmark fixtures**. The fixture code knows which streams to measure and which controls to vary. Automatic Anderson grouping in the NeqSim solver uses the process graph. There is no grouping configuration in the runner.

| Folder | Process |
| --- | --- |
| A | One absorption and regeneration train |
| B | One absorption train with two regeneration units |
| C | Two parallel gas feeds with heavy pseudocomponents and a shared regeneration train |
| D | Two absorption contacts in series |

Each process has 12 components, SRK-CPA with multiphase checks, two heat exchangers, a flash drum and recirculated stripping gas with a vent. Absorption and stripping contacts use equilibrium stages. These synthetic flowsheets support numerical comparisons. They do not establish physical accuracy against plant data.

## Run the no-ML benchmark

Use a checkout with the heat exchanger, Anderson, JSON, separator and equipment-start changes. The fork's `codex/teg-study-prerequisites` branch combines these dependencies. The example branches include that history. Run from the repository root with PowerShell and a JDK supporting the project's Java 17 bytecode.

```powershell
./mvnw.cmd -f pom-process.xml -DskipTests compile dependency:build-classpath "-Dmdep.outputFile=target/teg-classpath.txt"
$cp = (Resolve-Path -LiteralPath ./target/classes).Path + ';' + (Get-Content -LiteralPath ./target/teg-classpath.txt -Raw).Trim()
& ./examples/teg-initialization/Run-Anderson.ps1 -NeqSimClasspath $cp -OutputDirectory "$env:TEMP/teg-anderson" -Layouts A
```

Choose a new output directory. Omit `-Layouts A` for all four. The example classes are built outside the normal test suite. The script compiles the selected layout source directory together with the common classes. A and BCD implement different versions of the same fixture classes. Compile just one variant at a time.

The controls are saturation pressure and temperature, gas flow, TEG circulation, stripping return rate, stripping-gas heater temperature, reboiler temperature, condenser temperature, lean cooler temperature and flash pressure. Each layout uses the same ten vectors numbered 30 through 39. The order rotates across four arms. Warm arms start from independent copies of a nominal solution. The cost of creating that initial solution is recorded separately. Both cold arms have the same retry after an equipment exception. Failed warm arms restart from nominal before the next point. All timed retries and resets count.

## Recorded results

![Elapsed time with and without automatic Anderson grouping](results/anderson/elapsed-time.svg)

| Mean time on 32 matched inputs | Standard | Anderson | Reduction |
| --- | ---: | ---: | ---: |
| Cold | 265.0 s | 141.6 s | 46.6% |
| Warm | 189.1 s | 125.1 s | 33.9% |

Inputs 38 and 39 failed in every mode on all four layouts. Across all attempts, including those failures, cold time fell 35.3% and warm time fell 19.3%. One timing per mode and point was collected with overlapping JVMs on a laptop. Compare paired timings within the same experiment.

The [timings](results/anderson/timings.csv) include failures. The [comparison rows](results/anderson/comparisons.csv) show matched inputs, pass counts, largest differences and strict checks. The [phase log](results/anderson/phase_changes.csv) records the tiny phases that appeared or disappeared. The practical comparison ignores phases below a fraction of 10⁻⁶, matches the rest by phase type and checks mass and energy balances, controls, product quality, solver status and outlet properties. The [summary](results/anderson/summary.csv) reports ratios of summed elapsed time on identical input sets.

## Learned initialization

See [the separate four-layout ML experiment](LEARNED.md) for the saved models, optional refit and combined timings.
