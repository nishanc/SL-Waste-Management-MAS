# Experiments

All presets derive from the same base scenario (`default-council.json`, seed 42) and therefore
share the **same resources and the same external waste workload**; tests assert the workload is
bit-identical across presets. Reproduce everything with:

```powershell
.\gradlew.bat runHeadless '--args=--compare all'
```

The full reports are in `docs/results/` (one per pair); the dashboard's **Experiments** tab runs
the same pairs and plots both runs of a pair on the same axes.

## Presets

| Code | Name | Difference from B |
|---|---|---|
| A | Fixed-plan baseline | Trucks follow fixed cyclic routes (T1: N1→N2, T2: N3→N4, T3: N4→N1→N2→N3) and collect whatever is there; no tendering, bidding or reassignment. Facility slots are still booked (physical access control). |
| B | Coordinated MAS | Reference: contract-net tendering, bidding, award re-checks, facility slot negotiation. |
| C | Breakdown recovery | T2 breaks down at tick 80 — while loading at N1 and with N2 queued — repaired after 30 min. |
| D | Urgent collection | At tick 50, N3 receives +400 kg recyclable / +600 kg residual and becomes URGENT. |
| E | Small initial perturbation | T1 becomes available at tick 1 instead of tick 0. **Nothing else changes.** |
| A+C | Fixed plan + same breakdown | A with C's breakdown (for comparing adaptation). |
| F | Facility disruption | WF reduced to 1 unloading bay from tick 30 for 40 min. |

## Measured results (seed 42, 120 minutes)

Values from the runs in `docs/results/`, produced on the verification machine.

| Metric | A fixed | B coordinated | C breakdown | A+C fixed+breakdown | D urgent | E perturbed | F facility |
|---|---|---|---|---|---|---|---|
| Collected (kg) | 11 454 | 14 024 | 13 392 | 11 540 | 13 456 | 14 214 | 14 024 |
| Uncollected at end (kg) | 4 988 | 2 419 | 3 051 | 4 903 | 3 986 | 2 228 | 2 419 |
| Requests served / opened-not-served at end | 4 / 2 | 8 / 0 | 8 / 1 | 4 / 2 | 7 / 1 | 8 / 0 | 8 / 0 |
| Unserved (bounded retries exhausted) | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| Mean wait of served requests (min) | 16.0 | 17.9 | 21.0 | 16.0 | 16.9 | 19.6 | 17.9 |
| Travel (km) | 129.3 | 114.7 | 110.1 | 116.4 | 118.4 | 120.6 | 114.7 |
| Peak facility queue | 0 | 0 | 0 | 0 | 0 | 0 | 1 (WF) |
| ACL messages sent | 42 | 147 | 177 | 39 | 150 | 169 | 150 |
| Overflow | none | none | none | none | none | none | none |
| Mass-balance error (kg) | 0 | 0 | 0 | 0 | 0 | 0 | 0 |

(D's uncollected total includes the 1 000 kg injected by the urgent request.)

## Observations supported by the traces

**A vs B — coordination.** With identical trucks and workload, the coordinated MAS collected
2 569 kg more (+22 %) and drove 14.6 km less. Fixed routes keep visiting sites whether or not
they need service, while in B trucks go where requests are open. The cost is communication
(147 vs 42 ACL messages). Mean wait is not directly comparable: the fixed plan "served" only 4
threshold events and left 2 outstanding at the end (those are excluded from wait statistics, see
METRICS.md).

**B vs C — breakdown recovery (adaptation).** At tick 80 the trace shows: T2's loading at N1 is
interrupted (1 050 kg collected and kept on the broken truck, 893 kg left at N1, recorded
separately); T2 sends `CANCEL` with performative `failure` for N1 and N2; N1 closes its request
as PARTIAL and opens a new one for the remainder; N2 re-tenders; T1 and T3 bid independently;
T3 wins both, accepts N1 and **rejects N2 with `ETA_DEGRADED`** (the re-check catches the
conflicting award); N2 awards its next-best bid (T1), which accepts. Compared with B the
breakdown costs 631 kg of collection; compared with the fixed plan suffering the same breakdown
(A+C) the coordinated system still collects 1 852 kg more, because other trucks take over work
by negotiation while the fixed plan simply loses T2's route until the repair.

**B vs D — urgent request.** N3's next service moves from tick 77 (T1) to tick 63 (T2), 14
minutes earlier, through a new urgent tender. T2 is pulled to N3, so N1's second collection
(tick 71) is done by T1 instead of T2, and N2's second collection, which T2 had served at tick 93
in B, no longer happens before the end. Prioritising the urgent call displaces other
work; it is a re-allocation, not free capacity.

**B vs F — facility disruption.** Halving WF's bays produces the only facility queue observed
(1 truck), and the knock-on delay shifts T3's later arrival at RF from tick 83 to tick 87. Collection outcomes are unchanged: in this scenario WF's capacity is not
the bottleneck.

## Sensitivity to initial conditions (B vs E)

Delaying T1's availability by one tick changes **who** serves whom from the first minute: at
tick 0 T1 cannot bid, so the first three tenders go to T2/T3 instead, and every truck's route
diverges from its first arrival. Service order per neighbourhood (truck@tick):

```
N1: [T1@t10, T2@t71]   vs  [T2@t10, T3@t71]
N2: [T2@t11, T2@t93]   vs  [T3@t11, T3@t93]
N3: [T3@t12, T1@t77]   vs  [T1@t15, T1@t84]
N4: [T3@t32, T3@t107]  vs  [T2@t38, T1@t107]
```

Aggregate collection is almost unchanged (+191 kg, +1.4 %), but the *timing* of deliveries
differs strongly: at tick 119 the E trucks hold 8 503 kg still on board versus 5 141 kg in B, so
receipts at RF are 2 608 vs 4 408 kg. Travel differs by +5.9 km and mean wait by +1.8 min.

**Interpretation.** The system is sensitive to a small change in initial conditions at the level
of assignments, routes and delivery timing, while aggregate throughput is robust because the
trucks are interchangeable. Divergence alone does **not** prove mathematical chaos or a strict
butterfly effect: the model is discrete and finite, only one perturbation and one seed are shown,
and no separation rate (Lyapunov exponent) was measured. A stronger claim would need many seeds
and perturbation sizes.

## Emergent-pattern analysis (not scripted)

`PatternAnalysis` checks every run against fixed thresholds and reports "observed" only when the
measured value crosses them:

| Candidate pattern | Measure and threshold | Result |
|---|---|---|
| Repeated service partnerships | a neighbourhood with ≥ 3 visits where one truck made ≥ 75 % of them | **Observed only in the fixed-plan runs (A, A+C)** — N3 and N4 served by T2 3/4 times. This is a direct consequence of the scripted routes, so it is **not** evidence of emergence. Not observed in any coordinated run (neighbourhoods were visited at most twice in 120 min). |
| Workload concentration | Gini of kg collected per truck ≥ 0.30 | Not observed (Gini 0.05–0.25; highest in C, where the broken truck collects less). |
| Facility congestion | peak queue ≥ 2 or ≥ 10 queued truck-minutes | Not observed in any preset; F produced a single 1-truck queue. |

So, in the default scenario, no emergent pattern beyond the designed adaptive behaviour is
claimed. The breakdown response demonstrates adaptation; it is not counted as emergence. Longer
periods, more trucks or the heavier `festival-week.json` scenario are the obvious places to look
for partnerships or congestion; the analysis runs automatically on any exported run.
