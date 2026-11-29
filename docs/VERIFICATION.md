# Verification results and limitations

Everything below was actually executed on the development machine (Windows 11 Pro, Temurin JDK
25.0.5.1, Gradle 9.9.2 wrapper) on 21 Nov 2026. Nothing is reported as passing that was not run.

## 1. Dependency and framework checks

| Check | Command | Result |
|---|---|---|
| MaDKit 6.0.5 available on Maven Central; sources read (SimuLauncher, Scheduler, TickBasedScheduler, MethodActivator, Viewer, Agent, Message, Mailbox) | — | done before coding; only methods present in 6.0.5 are used |
| Two real MaDKit agents exchange a message | `gradlew verifyMessaging` | `send return code: SUCCESS`, reply `pong:ping`, same ConversationID — **OK** |
| Dependency versions resolved | `gradlew dependencies` | MaDKit 6.0.5, JavaFX 25 → 25.0.5, Jackson 2.22.4 |

## 2. Automated tests

`gradlew clean build` → **BUILD SUCCESSFUL, 29 tests, 0 failures, 0 errors, 0 skipped**
(JUnit XML in `build/test-results/test`, HTML report in `build/reports/tests/test`).

| Test class | What it verifies |
|---|---|
| `MadkitMessagingTest` | real MaDKit message exchange |
| `AclMessageTest` (5) | 22 FIPA performatives; all ACL parameters in the string encoding; cfp without reply-by rejected; performative must match type |
| `OrganizationTest` | MaDKit role counts per group; engine group separate; a truck plays roles in three groups |
| `NegotiationProtocolTest` (7) | cfp → propose → accept-proposal → agree order for every confirmed assignment; every send received; no request loaded twice and only by the confirmed truck; concurrent awards to a one-job truck → `BUSY` reject; `ETA_DEGRADED` → next bid awarded; partial collection leaves a remainder that is requested again; fixed plan sends no collection negotiation and follows its route |
| `StaleAndExpiryTest` | a real MaDKit probe agent sends a late slot ACCEPT (→ EXPIRED + failure OFFER_EXPIRED, never confirmed), a stale ACCEPT to N1 (→ STALE) and a cancel of an unknown reservation (→ STALE) |
| `IntegrityTest` (3) | for all 7 presets and every tick: mass balance, non-negative stocks/loads, truck compartment capacity, facility capacity, bays, overflow ⊆ stock; scarce RF capacity → `CAPACITY_EXHAUSTED` refusals and receipts ≤ capacity; bay reduction limits concurrent unloading without aborting any |
| `DisruptionTest` (2) | breakdown: collected vs uncollected recorded, onboard load and position unchanged while broken, CANCEL with `failure`, replacement truck confirmed for each cancelled request, BROKEN declines, repair; urgent: ledger `added` = 400/600 kg, urgent request served |
| `DeterminismTest` (4) | identical traces/events/metrics for repeated runs; paired presets share the exact workload; workload depends only on seed + neighbourhoods; E differs from B only in T1's start tick |
| `SessionControlTest` (3) | step = exactly one tick; command applied at next ENV_BEGIN; pause holds; run to end; finished run does not advance; shutdown kills scheduler, launcher and all agents; delay does not change results; reset reproduces the run |
| `RecordingReplayTest` (2) | strictly increasing shared sequence numbers; export of 7 files; JSON reload equals the original (events, messages, metrics, snapshots) |

## 3. Complete simulations

* `gradlew runHeadless` (default scenario, preset B): 120 ticks in ≈1 s, 14 024 kg collected,
  mass-balance error 0.000000 kg, 0 send failures, 3 stale messages (BID_REJECTED that reached a
  truck after it had dropped the bid — expected and harmless).
* `gradlew runHeadless '--args=--compare all'`: all six pairs (12 runs, each in its own MaDKit
  kernel) completed; reports in `docs/results/`.
* `festival-week.json` (seed 7) runs: 14 869 kg collected, 0 kg mass-balance error.

## 4. GUI verification

A graphical desktop was available. The dashboard was launched (`gradlew run` / `installDist`)
and **exercised by the scripted self-test** `gradlew uiSelfTest`, which fires the dashboard's
real buttons on the JavaFX thread and checks the displayed state. Result: **UI SELF-TEST PASSED,
15/15 checks**:

session created · Step = one tick per press · Start runs · Break down truck → T2 shown BROKEN ·
Raise urgent request → event logged and ledger updated · Apply bay reduction → WF shows 1 bay ·
Pause holds at a tick boundary · feed holds records · run completes · Export writes run.json +
CSV · replay labelled REPLAY · replay shows recorded tick 60 · leaving replay starts a fresh run ·
paired sensitivity experiment completes.

Later additions to the same self-test (now **23/23 checks**):
- the 2 000 ms delay slider, with Pause still taking effect immediately;
- pinch zoom of the message feed text;
- the optional MaDKit agent windows: 10 windows open, T1's and N1's windows show their MaDKit log,
  closing a window keeps its agent alive, and the windows close on reset.

Screenshots written by the self-test (`build/ui-selftest/*.png`) were inspected: map with
locations, fill bars, routes, broken-truck marker and legend; communication graph; message feed
with status colouring; inspector; metrics charts; replay; experiment table and charts.

Not exercised by the script (manual checks recommended): the native file-chooser dialogs
("Load scenario JSON…", "Open replay…" — the replay itself was loaded through the same code
path), mouse dragging of sliders, mouse clicks on map items, the message-type filter menu and
window resizing. Suggested manual steps: run the demo script in DEMO_GUIDE.md.

## 5. Limitations and honest notes

* **FIPA scope**: message structure and performatives follow FIPA; content language is JSON (not
  FIPA-SL), transport is MaDKit, no FIPA AMS/DF/MTP.
* **Emergent patterns**: in the default scenario no partnership, workload-concentration or
  congestion pattern was observed in coordinated runs; the partnerships flagged in the fixed-plan
  runs come from the scripted routes. See EXPERIMENTS.md.
* **Sensitivity**: one seed and one perturbation; divergence is shown, chaos is not claimed.
* **Preset C timing** was chosen after inspecting run B so that the breakdown hits a truck that is
  mid-collection with queued work (otherwise a breakdown can happen when the truck holds no
  commitments, which demonstrates little).
* **Model simplifications**: constant truck speed, no traffic; one loading point per
  neighbourhood; loading is minute-by-minute, unloading is atomic after a fixed duration; trucks'
  ETA estimates assume no facility queue beyond one unloading time; parameters (score weights,
  thresholds, capacities) are plausible but not calibrated to real data.
* **Facility admission**: reservation start times are planning targets; physical admission orders
  present trucks by reservation start, so a truck arriving early may use a free bay.
* **End of run**: messages sent in the final tick are in flight; waste on trucks is reported as
  collected but not delivered.
* **MaDKit 6.0.5 workaround**: `MadkitCompat` pre-populates a private static cache in
  `madkit.kernel.Agent` via reflection to avoid a reproduced race when kernels are started and
  stopped back to back. A future MaDKit version could rename that field; the code then prints a
  warning and continues without the pre-warm.
* **Console warnings** (harmless): JavaFX "Unsupported JavaFX configuration: classes were loaded
  from 'unnamed module'" (JavaFX on the classpath) and an SLF4J "no providers" notice from a
  MaDKit dependency.
* The dashboard is designed for screens ≥ 1366 × 768 and opens maximised.
