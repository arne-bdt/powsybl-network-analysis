# Security analysis: violations of different limit types in one limits group replace each other, and give false new violations after a contingency

*This is related to issue [#1587](https://github.com/powsybl/powsybl-network-analysis/issues/1587) "Only last limit type is returned". That issue describes the lost violation (effect 1 below). This text adds a second effect, a false new violation after a contingency (effect 2), and a proposed correction with a test.*

## Summary

An operational limits group can contain limits of more than one type: `CURRENT`, `ACTIVE_POWER` and `APPARENT_POWER`. `LimitViolationManager` keeps the violations in a map. The key contains the branch, the side and the identifier of the group, but not the type. Thus:

1. **A violation is lost.** If one side of a branch violates limits of two types, `getLimitViolations()` contains only the type that is examined last.
2. **An unchanged violation looks new.** After a contingency, each violation is compared with the violation of the base case that has the same key. This can be a violation of a different type. Violations of different types are never equivalent. Thus the analysis reports the violation, although nothing changed.

Effect 2 has the larger consequence: one branch that violates two types of limits in the base case can appear in the result of each contingency.

## Versions

The output is the same with both versions:

- OpenLoadFlow 3.0.2 with powsybl-core 7.5.1
- `main` at commit `3ead777c` (3.1.0-SNAPSHOT) with powsybl-core 7.5.0

Java 25, Linux x86_64.

## Code

All temporary limits are higher than the permanent limit.

```java
import com.powsybl.contingency.Contingency;
import com.powsybl.contingency.violations.LimitViolation;
import com.powsybl.iidm.network.LoadingLimitsAdder;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.OperationalLimitsGroup;
import com.powsybl.iidm.network.test.EurostagTutorialExample1Factory;
import com.powsybl.security.SecurityAnalysis;
import com.powsybl.security.SecurityAnalysisResult;
import java.util.List;

public class LimitTypes {

    public static void main(String[] args) {
        run("A: only a current limit", 400, 0);
        run("B: only an apparent power limit", 0, 280);
        run("C: both types in one group", 400, 280);
        run("D: both types in one group, no violation in the base case", 500, 350);
    }

    static void run(String title, double current, double apparentPower) {
        Network network = EurostagTutorialExample1Factory.createWithMoreGenerators();
        OperationalLimitsGroup group = network.getLine("NHV1_NHV2_1").getOrCreateSelectedOperationalLimitsGroup1();
        if (current > 0) {
            addLimits(group.newCurrentLimits(), current);
        }
        if (apparentPower > 0) {
            addLimits(group.newApparentPowerLimits(), apparentPower);
        }
        // GEN and GEN2 are at the same bus. Without GEN2, the flow of the line does not change.
        List<Contingency> contingencies = List.of(Contingency.generator("GEN2"), Contingency.line("NHV1_NHV2_2"));
        SecurityAnalysisResult result = SecurityAnalysis.run(network, contingencies).getResult();
        System.out.println(title);
        print("base case", result.getPreContingencyResult().getLimitViolationsResult().getLimitViolations());
        result.getPostContingencyResults().forEach(r -> print("loss of " + r.getContingency().getId(), r.getLimitViolationsResult().getLimitViolations()));
    }

    // The temporary limits are higher than the permanent limit.
    static void addLimits(LoadingLimitsAdder<?, ?> adder, double permanent) {
        adder.setPermanentLimit(permanent)
                .beginTemporaryLimit().setName("10'").setAcceptableDuration(600).setValue(1.25 * permanent).endTemporaryLimit()
                .beginTemporaryLimit().setName("1'").setAcceptableDuration(60).setValue(1.5 * permanent).endTemporaryLimit()
                .add();
    }

    static void print(String state, List<LimitViolation> violations) {
        System.out.println("  " + state + ": " + (violations.isEmpty() ? "none" : ""));
        violations.forEach(v -> System.out.printf("    %s %.1f > %.1f (%s)%n", v.getLimitType(), v.getValue(), v.getLimit(), v.getLimitName()));
    }
}
```

## Actual output

```
A: only a current limit
  base case: 
    CURRENT 456.8 > 400.0 (permanent)
  loss of GEN2: none
  loss of NHV1_NHV2_2: 
    CURRENT 1008.9 > 600.0 (1')
B: only an apparent power limit
  base case: 
    APPARENT_POWER 318.2 > 280.0 (permanent)
  loss of GEN2: none
  loss of NHV1_NHV2_2: 
    APPARENT_POWER 696.0 > 420.0 (1')
C: both types in one group
  base case: 
    APPARENT_POWER 318.2 > 280.0 (permanent)
  loss of GEN2: 
    CURRENT 456.8 > 400.0 (permanent)
  loss of NHV1_NHV2_2: 
    APPARENT_POWER 696.0 > 420.0 (1')
D: both types in one group, no violation in the base case
  base case: none
  loss of GEN2: none
  loss of NHV1_NHV2_2: 
    APPARENT_POWER 696.0 > 525.0 (1')
```

A and B are correct. In C and D, the line has the same flows, but the result is different:

| Case | State | Expected | Actual | Effect |
|---|---|---|---|---|
| C | base case | `CURRENT` 456.8 A and `APPARENT_POWER` 318.2 MVA | only `APPARENT_POWER` | 1, lost |
| C | loss of GEN2 | none, because the flow of the line does not change (compare A and B) | `CURRENT` 456.8 A | 2, false new violation |
| C | loss of NHV1_NHV2_2 | `CURRENT` 1008.9 A and `APPARENT_POWER` 696.0 MVA | only `APPARENT_POWER` | 1, lost |
| D | loss of NHV1_NHV2_2 | `CURRENT` 1008.9 A and `APPARENT_POWER` 696.0 MVA | only `APPARENT_POWER` | 1, lost |

If the two types are in two different groups, and both groups are selected, the result is as expected.

## Expected output

```
A: only a current limit
  base case: 
    CURRENT 456.8 > 400.0 (permanent)
  loss of GEN2: none
  loss of NHV1_NHV2_2: 
    CURRENT 1008.9 > 600.0 (1')
B: only an apparent power limit
  base case: 
    APPARENT_POWER 318.2 > 280.0 (permanent)
  loss of GEN2: none
  loss of NHV1_NHV2_2: 
    APPARENT_POWER 696.0 > 420.0 (1')
C: both types in one group
  base case: 
    CURRENT 456.8 > 400.0 (permanent)
    APPARENT_POWER 318.2 > 280.0 (permanent)
  loss of GEN2: none
  loss of NHV1_NHV2_2: 
    CURRENT 1008.9 > 600.0 (1')
    APPARENT_POWER 696.0 > 420.0 (1')
D: both types in one group, no violation in the base case
  base case: none
  loss of GEN2: none
  loss of NHV1_NHV2_2: 
    CURRENT 1008.9 > 750.0 (1')
    APPARENT_POWER 696.0 > 525.0 (1')
```

This is the output of `main` with the correction below.

## Cause

`open-loadflow/src/main/java/com/powsybl/openloadflow/sa/LimitViolationManager.java`, at commit `3ead777c`:

- Line 110: `addBranchLimitViolation` makes the key `((subjectId, side), operationalLimitsGroupId)`. The type is absent.
- Lines 185, 191 and 197: for each side, the detection examines the current, then the active power, then the apparent power. All use the same key.
- Lines 102 and 105: `violations.put(key, ...)` replaces the violation of the type before. This is effect 1.
- Line 100: `reference.violations.get(key)` can return a violation of a different type. Then `violationWeakenedOrEquivalent` (line 312) returns `false`, and the violation is added as a new one. This is effect 2.

In case C, the reference contains only `APPARENT_POWER`. After the loss of GEN2, `CURRENT` is compared with it and is added. `APPARENT_POWER` is then compared with itself. It is equivalent, thus it is not added, and the `CURRENT` violation stays.

The DC security analysis has the same two effects. With version 3.0.2, `setDc(true)`, and a current and an active power limit in one group (case C), the base case shows only `ACTIVE_POWER` 300.0 > 280.0. The loss of GEN2 then shows the false new violation `CURRENT` 455.8 > 400.0.

## Proposed correction

Add the limit type to the key of the branch violations:

```java
private static Triple<String, ThreeSides, LimitViolationType> getSubjectIdSideType(LimitViolation limitViolation) {
    return Triple.of(limitViolation.getSubjectId(), limitViolation.getSide(), limitViolation.getLimitType());
}

private void addBranchLimitViolation(LimitViolation limitViolation) {
    addLimitViolation(limitViolation, Pair.of(getSubjectIdSideType(limitViolation), limitViolation.getOperationalLimitsGroupId()));
}
```

The complete patch contains a new test, `testCurrentAndApparentPowerLimitViolationsInSameLimitsGroup`. It fails without the correction.

Two existing tests in `OpenSecurityAnalysisTest` need a different number: `testActivePowerLimitViolations` and `testApparentPowerLimitViolations`. In both, the line `L1` has a current limit and a power limit in the same group. They expect 2 violations after the loss of `L2`, and the correct number is 3. The current violation of `L1` was lost.

With the patch, all tests of the module `open-loadflow` pass (1506 tests, 4 of them skipped).

**Change for users:** the results can contain more violations for one side of a branch, one for each type.
