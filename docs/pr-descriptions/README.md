# NeqSim draft pull requests

These five proposals target [equinor/neqsim master](https://github.com/equinor/neqsim/tree/master). Each row links a source branch in the Sviatose fork to its proposed title and complete Markdown body. The documentation branch itself is only an index.

| # | Source branch | Suggested title | Description | Focused tests passed |
|---:|---|---|---|---:|
| 1 | [codex/rachford-rice-phase-splits](https://github.com/Sviatose/neqsim/tree/codex/rachford-rice-phase-splits) | fix(flash): stabilize two-term Rachford-Rice phase splits | [PR body](1-pr.md) | 50 |
| 2 | [codex/newton-stationary-roots](https://github.com/Sviatose/neqsim/tree/codex/newton-stationary-roots) | fix(math): handle zero curvature and repeated roots in polynomial Newton solves | [PR body](2-pr.md) | 17 |
| 3 | [codex/inactive-adjuster-convergence](https://github.com/Sviatose/neqsim/tree/codex/inactive-adjuster-convergence) | fix(process): skip inactive adjusters during hybrid and progress convergence checks | [PR body](3-pr.md) | 18 |
| 4 | [codex/phase-composition-units](https://github.com/Sviatose/neqsim/tree/codex/phase-composition-units) | fix(thermo): correct component molar rates and volume fractions in phase compositions | [PR body](4-pr.md) | 20 |
| 5 | [codex/phase-simulation-benchmarks](https://github.com/Sviatose/neqsim/tree/codex/phase-simulation-benchmarks) | test(perf): benchmark phase splits, flash calculations and recycle execution | [PR body](5-pr.md) | 20 |

The [branch manifest](branches.json) records the tested commit IDs, test selections and comparison links. The proposal numbers are local labels. The branches were tested independently against [c7d150ab67](https://github.com/equinor/neqsim/commit/c7d150ab67ffb1120678a22124d897e2ce0a74a3) on 18 December 2026. Some selections overlap.

The same 26 regression checks produced 18 failures on that baseline and zero with the four fixes combined. The repeated binary and cubic timings in the descriptions are for individual calculations. They do not establish a speedup for a full simulation.
