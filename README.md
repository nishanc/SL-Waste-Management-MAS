# CleanLanka MAS

A multi-agent system for municipal waste collection and recycling in a **fictional** Sri Lankan
urban council (the "Kelani Riverside Urban Council"). Built with **Java 25**, **MaDKit 6.0.5**
(real MaDKit agents, organisation, mailboxes, simulation scheduler, activators and viewer) and a
**JavaFX** dashboard. Agents negotiate through **FIPA-ACL-structured messages** carried by MaDKit.

![](./animation.gif)

Focus: agent autonomy, communication, coordination and negotiation, cooperation
and competition for limited resources, adaptation after a truck breakdown or an urgent request,
and sensitivity to small changes in initial conditions — all observable in the dashboard and in
exported traces.

No API keys, cloud services, external datasets or database servers are needed.

---

## 1. Verified versions

These versions were downloaded, compiled against and run on the development machine
(Windows 11, 21 Nov 2026):

| Component | Version | How it was verified |
|---|---|---|
| JDK | Eclipse Temurin **25.0.5.1+2** (LTS) | `java -version`; build fails fast on JDK < 25 |
| Gradle (wrapper) | **9.9.2** (SHA-256 pinned in `gradle-wrapper.properties`) | `gradlew` downloaded and ran it |
| MaDKit | **io.github.fmichel:madkit:6.0.5** (Maven Central) | sources jar read; `verifyMessaging` task and `MadkitMessagingTest` exchange real messages |
| JavaFX | **25.0.5** (`win` classifier; MaDKit 6.0.5 requires JavaFX 25) | dependency tree; dashboard launched |
| Jackson databind | **2.22.4** | JSON scenario/run files round-trip in tests |
| JUnit | **5.14.4** (Jupiter) | 29 tests executed |

MaDKit's transitive dependencies (ControlsFX 11.2.5, ChartFx 11.3.1, commons-configuration2
2.15.1, …) are resolved by Gradle from the published POM.

---

## 2a. Quick start without setting JAVA_HOME (recommended)

`run.ps1` finds an installed JDK 25+ automatically (registry, common install folders, PATH) and
sets `JAVA_HOME` for its own process only — nothing on the machine is changed.

```powershell
cd D:\CleanLankaMAS
.\run.ps1                                   # dashboard
.\run.ps1 build                             # compile + all tests
.\run.ps1 headless -AppArgs "--preset C"    # one headless run (exports to runs\)
.\run.ps1 compare                           # all paired experiments
.\run.ps1 selftest                          # scripted GUI exercise
.\run.ps1 jdk                               # just show which JDK would be used
.\run.ps1 run -JdkPath "D:\tools\jdk-25"    # use a specific JDK folder
```

If PowerShell refuses to run scripts (execution policy), use the wrapper instead, which works
from cmd or by double-click: `.\run.cmd`, `.\run.cmd build`,
`.\run.cmd headless -AppArgs "--preset C"`.

## 2. Windows setup (manual alternative)

1. Install a **JDK 25** (for example Eclipse Temurin 25 from <https://adoptium.net>).
2. Point `JAVA_HOME` at it for the current terminal.

PowerShell:

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-25.0.5.10002-hotspot"   # adjust to your install
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
java -version          # must report 25
cd D:\CleanLankaMAS    # the project folder
```

Command Prompt:

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-25.0.5.10002-hotspot
set PATH=%JAVA_HOME%\bin;%PATH%
cd /d D:\CleanLankaMAS
```

The first Gradle command downloads Gradle 9.9.2 and the dependencies (internet required once).

## 3. Build, test, run (Windows)

| Goal | Command (PowerShell or cmd, in the project folder) |
|---|---|
| Build + run all tests | `.\gradlew.bat build` |
| Tests only | `.\gradlew.bat test` (report: `build\reports\tests\test\index.html`) |
| Two-agent MaDKit check | `.\gradlew.bat verifyMessaging` |
| **Open the dashboard** | `.\gradlew.bat run` |
| Headless default run (exports JSON + CSV to `runs\`) | `.\gradlew.bat runHeadless` |
| Headless preset, e.g. breakdown | `.\gradlew.bat runHeadless '--args=--preset C'` |
| All paired experiments | `.\gradlew.bat runHeadless '--args=--compare all'` |
| Sensitivity experiment only | `.\gradlew.bat runHeadless '--args=--compare SENSITIVITY'` |
| Other seed / scenario | `.\gradlew.bat runHeadless '--args=--preset B --seed 7 --scenario festival-week.json'` |
| Scripted GUI exercise | `.\gradlew.bat uiSelfTest` (report + PNGs in `build\ui-selftest\`) |
| Stand-alone launcher | `.\gradlew.bat installDist` then `build\install\cleanlanka-mas\bin\cleanlanka-mas.bat` |

In `cmd.exe` write the args with double quotes: `gradlew.bat runHeadless --args="--preset C"`.

Presets: `A` fixed plan, `B` coordinated MAS, `C` breakdown, `D` urgent request,
`E` small perturbation, `A+C` fixed plan with the same breakdown, `F` facility disruption.
Pairs: `BASELINE_VS_COORDINATED`, `COORDINATED_VS_BREAKDOWN`, `BREAKDOWN_FIXED_VS_COORDINATED`,
`COORDINATED_VS_URGENT`, `SENSITIVITY`, `COORDINATED_VS_FACILITY`.

Each headless run writes `runs\<runId>\` with `run.json` (complete record, replayable),
`metrics.csv`, `messages.csv`, `events.csv`, `requests.csv`,
`truck_neighbourhood_collections.csv` and `summary.csv`.

## 4. Using the dashboard

1. Choose a scenario, preset and seed, then **New run / Reset**.
2. **Start**, **Pause** (stops at a tick boundary), **Step** (exactly one tick), **Delay per tick**
   slider 0–2000 ms (presentation only — results do not change; verified by a test; Pause/Step
   still respond immediately at long delays).
   **Zoom:** on the map and the communication graph pinch (or Ctrl+scroll) to zoom around the
   pointer, two-finger scroll or drag to pan, double-click to reset. In the message feed, agent
   inspector and event log pinch / Ctrl+scroll / Ctrl+= Ctrl+- Ctrl+0 change the text size.
3. Disruptions (left panel): **Break down truck** / **Repair now**, **Raise urgent request**,
   **Apply bay reduction**. Commands are queued and applied at the start of the next tick.
4. Tabs: **Map & communication** (click a truck/neighbourhood/facility to inspect it),
   **Message feed** (filters + FIPA-ACL detail), **Agent inspector**, **Metrics**,
   **Experiments** (paired runs, identical axes), **Event log**.
5. Optional **MaDKit agent windows** (toolbar checkbox, applies at the next *New run / Reset*):
   opens MaDKit's classic per-agent output window for each of the 10 application agents, next to
   the dashboard, showing what each agent sends, receives and decides. Closing one of these
   windows only hides it (MaDKit's default would kill the agent); they close automatically on
   reset. Results are identical with or without them.
6. **Export JSON + CSV** saves the live run; **Open replay…** loads any `run.json` and replays
   recorded snapshots (clearly labelled REPLAY; no decision is re-executed).

A 5–7 minute demonstration script is in [docs/DEMO_GUIDE.md](docs/DEMO_GUIDE.md).

## 5. Documentation

| Document | Content |
|---|---|
| [LESSON_01_DOMAIN.md](LESSON_01_DOMAIN.md) | Learning guide 1: the domain and what is modelled |
| [LESSON_02_FIRST_SIMULATION.md](LESSON_02_FIRST_SIMULATION.md) | Learning guide 2: hands-on lab, minute by minute, with answers |
| [LESSON_03_AGENTS.md](LESSON_03_AGENTS.md) | Learning guide 3: the agents, what they know and how they decide (with code) |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Architecture, agent responsibilities, MaDKit groups/roles/mailboxes/scheduling/viewers, threading, determinism |
| [docs/PROTOCOL.md](docs/PROTOCOL.md) | FIPA-ACL message structure, message types, sequence and state-transition diagrams, deadlines, stale/expiry rules |
| [docs/METRICS.md](docs/METRICS.md) | Metric definitions, mass-balance ledger, treatment of unfinished requests |
| [docs/EXPERIMENTS.md](docs/EXPERIMENTS.md) | Presets A–F, measured paired results, sensitivity caveat, emergent-pattern analysis |
| [docs/DEMO_GUIDE.md](docs/DEMO_GUIDE.md) | Demonstration script and MAS-feature → observable-demonstration table |
| [docs/VERIFICATION.md](docs/VERIFICATION.md) | What was actually run, results, GUI verification, limitations |
| `docs/results/*.txt` | Paired-experiment reports produced by `--compare all` (seed 42) |

## 6. Project layout

```
src/main/java/lk/cleanlanka/mas/
  acl/         FIPA-ACL message (extends madkit.kernel.Message), performatives, content records
  agents/      NeighbourhoodAgent, TruckAgent, FacilityAgent (+ CleanLankaAgent base)
  sim/         CleanLankaLauncher (SimuLauncher), WasteScheduler, WasteEnvironment,
               WasteViewer (MaDKit Viewer), EventRecorder, SimulationSession, PhaseActivator
  config/      ScenarioConfig (JSON), WorkloadPlan (seeded external workload), ExperimentPreset
  record/      events, message trace, metrics, snapshots, RunRecord, JSON/CSV export
  experiment/  ExperimentRunner, PairedComparison, PatternAnalysis
  ui/          JavaFX dashboard
  cli/         HeadlessMain
  verify/      MinimalMessagingExample (stage-1 two-agent check)
src/main/resources/scenarios/   default-council.json, festival-week.json
src/test/java/...               29 JUnit 5 tests (headless)
```

## 7. Key assumptions (see the docs for detail)

* One tick = one simulated minute; distances in km, waste in kg; 120-minute period by default.
* Loading transfers waste minute by minute (so an interrupted collection splits collected and
  uncollected quantities exactly); unloading transfers atomically when its fixed duration ends,
  and an interrupted unloading leaves the waste on the truck.
* Each neighbourhood has one loading point (one truck loads at a time).
* The fixed-plan baseline still books facility slots — that is physical bay access control, not
  collection allocation.
* "Delivered to the recycling facility" is a receipt, not proof of completed recycling.
* All places, names and numbers are synthetic.

## 8. Honest status

All 29 automated tests pass; a full default simulation and all paired experiments run headless;
the GUI was launched on this machine and exercised by the scripted self-test (15/15 checks). Known
limitations are listed in [docs/VERIFICATION.md](docs/VERIFICATION.md).
