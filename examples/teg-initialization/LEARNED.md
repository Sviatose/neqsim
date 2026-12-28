# Learned starts for four TEG layouts

The [main example](README.md) describes the physical fixtures and how to build the NeqSim classpath. Each layout has a separate process definition, saved model, nominal training result and scenario design. The nominal training point supplies both warm arms with the same starting state. Neither arm receives any held-out solution.

## Running the example

Use a new output directory for each invocation. The example runs separately from Maven's test suite. PowerShell examples below assume the absolute classpath `$cp` from the main example.

```powershell
$runner = './examples/teg-initialization/Run-Learned.ps1'
& $runner -NeqSimClasspath $cp -Layouts A -Mode CheckSaved -OutputDirectory "$env:TEMP/teg-model-check"
& $runner -NeqSimClasspath $cp -Layouts A -Mode Saved -OutputDirectory "$env:TEMP/teg-saved"
& $runner -NeqSimClasspath $cp -Layouts A -Mode Refit -OutputDirectory "$env:TEMP/teg-refit"
```

- **CheckSaved** reads a stored model and exercises the input bounds, explicit controls and rejection of invalid predictions.
- **Saved** reads the model and nominal point and performs the four-way evaluation. This skips acquisition and fitting.
- **Refit** solves the acquisition and validation design again, fits the two selected policies, saves and reloads the model and evaluates it. The full study can take hours. This mode retains the original policy choice.

Omit `-Layouts A` for all four layouts. The runner writes measurements to each output layout's `full/test` subdirectory. The saved-model replay option was added when packaging the study. The archived measurements used a freshly fitted model reloaded from JSON.

## What is learned

The first 24 vectors are training candidates. The next six are reserved for validation and the last ten for evaluation. Fitting requires at least twelve successful training points. Candidate policies were compared by validity and pass counts, with a penalty for rejected or failed predictions. The [selection table](results/learned/selection.csv) records those comparisons.

The selected model combines ridge regression on normalized controls with a second fit that includes physical features, weighted 75% and 25%. It predicts temperatures, rates and compositions for four returns, condenser feedback and additional equipment temperatures. A warm process uses a predicted change if every control moved by less than 9% of its range and an absolute prediction for a larger move. The model checks its schema, process fingerprint, component order and control bounds. The fingerprint depends on the exact UTF-8 process file. A new layout requires compatible mappings and new training.

The experiment precomputes the inlet gas path and applies guarded numerical updates during convergence. The learned model and the historical update code are specific to the benchmark. The general automatic Anderson implementation is evaluated separately in the [no-ML comparison](README.md). All arms require a rigorous solve and check inputs, physical balances and differences in the resulting streams.

## Interpreting the results

![Elapsed time by simulation](results/learned/elapsed-time.svg)

| Mean on matching inputs | Standard | Combined method | Time saved |
| --- | ---: | ---: | ---: |
| Cold, 32 verified | 279.9 s | 132.9 s | 52.5% |
| Warm, 32 verified | 197.2 s | 116.3 s | 41.0% |
| Cold, all 40 | 275.6 s | 156.0 s | 43.4% |
| Warm, all 40 | 255.2 s | 142.4 s | 44.2% |

The combined method was faster on 32 of 32 verified cold starts and 29 of 32 verified warm starts. All four modes failed on the same two points in each layout. Timings include initialization, input changes or construction, solve, checks and online retries. Acquisition, fitting and load costs are reported separately. The four layouts used overlapping JVMs and repeated the same ten evaluation inputs. The absolute times and differences from the independently timed Anderson study cannot isolate the incremental benefit of ML.

See the [timings](results/learned/measurements.csv), [summary](results/learned/summary.csv), [acquisition costs](results/learned/acquisition.csv), [initialization overhead](results/learned/overhead.csv), [convergence chart](results/learned/convergence.svg) and [runtime breakdown](results/learned/runtime-drivers.svg).
