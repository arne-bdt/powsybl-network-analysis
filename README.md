# Possible contributions to PowSyBl Network Analysis (OpenLoadFlow)

These are notes. No pull request exists. They come from the work on [cimnemom](https://github.com/arne-bdt/cimnemom).

## Limit types in one group: lost and false violations (ready, branch `limit-types-in-one-group`, 2026-12-27)

`limit-types/report.md` and `limit-types/correction.patch` (with a test; all 1506 tests of open-loadflow pass).
The cause is already known: issue #1587 in powsybl/powsybl-network-analysis (new name of the repository). It does not describe the false new violation after an outage.
Recommendation: a comment in #1587 and an offer of the branch, not a new issue. The commit needs a line `Signed-off-by`.
The error does not depend on the wrong short-time limits (500 A) in our test grid.

## Network cache and LoadDetail (not started)

`NetworkCache.checkIfSupportedLoadUpdate` rejects each load with the extension `LoadDetail`. The CGMES import sets it for all loads. It matters only if the slack is distributed to conform loads.
Measured after a change of one load: 350 ms without the cache, 73 ms with the cache.

## Lines in the network cache (not started)

`disconnect()` and `connect()` of a line discard the cache (reason `LINE_beginDisconnect`), 350 ms.

## A failed calculation becomes a success after a repetition

`AcLoadFlowFromCache.run(AcLfValue)` calls `setNetworkUpdated(false)` after each run, also if the run has no solution.
The next run with the same network and parameters then skips the calculation and returns `CONVERGED` with 0 iterations and a mismatch of 0 MW.
Observed with 3.0.2; the code of `main` (3ead777, 2026-12-24) is the same. Idea: call `setNetworkUpdated(false)` only after a success, and keep the last result for an unchanged network.

## Security analysis: generators at a reactive limit keep the state of the base case (found 2026-12-27, OpenLoadFlow 3.0.2)

**Observation.** With `useReactiveLimits=true`, an outage in `AcSecurityAnalysis` starts with the PV/PQ state that the base case has at its end. In a grid with a high load
(Svedala of the ReliCapGrid models, 183 outages of single elements):

| | no solution | more than 5 A different from a separate power flow |
|---|---|---|
| OpenLoadFlow 3.0.2 | 47 | 30 of the other 136 |
| all buses with a `QLimitType` get the voltage control back before each outage | 0 | 1 |

Without the reactive limits, all 183 agree. `maxOuterLoopIterations`, `reactiveLimitsMaxPqPvSwitch` and `stateVectorScalingMode` do not help.
A separate power flow finds the same solution from the voltages of the base case as from flat values. Thus the start voltages are not the cause.

**Cause (assumption).** `NetworkState.restore()` also restores `voltageControlEnabled = false`, the frozen target Q and `qLimitType`. `ReactiveLimitsOuterLoop` gives the control back
only after a converged Newton-Raphson. If the first one does not converge, this never happens. The remaining differences are different stable PV/PQ combinations.

**Correction in cimnemom.** A subclass overrides `runPostContingencySimulation`. See `Outages.java` of the PowSyBl module.
The time for an outage increases approximately three times in a grid with 7500 lines (28 generators at a limit).

**Possible contribution.** A parameter of `OpenSecurityAnalysisParameters`, or a second attempt with all controls after a failure. The second attempt alone removes the 47 failures,
and costs time only for them.

**Second observation.** `contingencyPropagation=true` (the usual value) needs several minutes for the preparation of 8900 contingencies, if the data has no breakers:
`PropagatedContingency.createList` goes through the complete voltage level for each one. One result for each voltage level could be kept.

`SecurityAnalysisReactiveLimits.java` is the experiment for the section about generators at a reactive limit. It needs other helper classes, thus it does not compile alone.
