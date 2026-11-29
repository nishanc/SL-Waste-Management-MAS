# Architecture

## 1. Overview

```
                 JavaFX application thread                          MaDKit kernel (one per run)
  ┌──────────────────────────────────────────────┐        ┌───────────────────────────────────────────────────────┐
  │ CleanLankaApp (dashboard)                    │        │ CleanLankaLauncher  (madkit.simulation.SimuLauncher)  │
  │  Map · Comm graph · Feed · Inspector ·       │ frames │   ├─ WasteEnvironment (SimuEnvironment) physical world │
  │  Metrics · Experiments · Event log           │◄───────┤   ├─ WasteScheduler   (TickBasedScheduler) + 9 phase   │
  │                                              │ queue  │   │                     activators                     │
  │  run/pause/step ─► SchedulingMessage ───────────────────►   ├─ WasteViewer      (madkit.simulation.Viewer)        │
  │  disruptions    ─► UserCommand queue ─────────────────────►   ├─ EventRecorder    (monitoring/observer)          │
  └──────────────────────────────────────────────┘        │   ├─ NeighbourhoodAgent ×4  (collection/requester)     │
                                                           │   ├─ TruckAgent ×3          (collector, transporter)   │
         SimulationSession: creates the kernel,            │   └─ FacilityAgent ×2       (recycler / disposal_op.)  │
         launches the launcher, shuts it down              │         ▲             ACL messages via MaDKit           │
                                                           │         └──── send / reply / broadcastWithRole ─────────│
                                                           └───────────────────────────────────────────────────────┘
```

Every run (live, headless, test, experiment side) gets its **own MaDKit kernel**
(`new Madkit("--headless", …)`), so runs are isolated and can be reset or run back to back.

## 2. Agents and responsibilities

| Agent (class) | MaDKit roles (community `CleanLanka`) | Objective | Decides | Local knowledge |
|---|---|---|---|---|
| `NeighbourhoodAgent` ×4 | `collection/requester` | timely service, low overflow | when to request, which bid to award (documented score), retries, reallocation, unserved | own stock (perceived), own urgency, received bids/declines/status, the map |
| `TruckAgent` ×3 | `collection/collector`, `processing/transporter`, `monitoring/reporter` | feasible collections, reasonable travel and workload | bid or decline, accept/reject awards (re-check), order of jobs, when/where to unload, physical action each tick, breakdown reporting | own position, load, status, commitments, reservations; map; public facility locations and unload times; received messages |
| `FacilityAgent` ×2 | `processing/recycler` (RF) or `processing/disposal_operator` (WF), `monitoring/reporter` | feasible unloading schedule within capacity | offer/refuse slots, confirm, expire offers, withdraw no-shows, re-plan after bay reduction | own bays, receipts, reservations, observed queue |
| `EventRecorder` | `monitoring/observer` | record the run | nothing (instrumentation) | — |
| `WasteViewer` (MaDKit `Viewer`) | `ENGINE/VIEWER` + `monitoring/observer` | publish frames to the UI | nothing | latest snapshot |
| `WasteEnvironment` (MaDKit `SimuEnvironment`) | `ENGINE/ENV`, `model/ENV` | authoritative physics | **validates** actions; never allocates work | whole world |
| `WasteScheduler` (MaDKit `TickBasedScheduler`) | `ENGINE/SCHEDULER_ROLE` | advance time | nothing: activates behaviours in phase order | — |

Agents are genuine MaDKit agents (`SimuAgent` subclasses) with **private state** and their own
**MaDKit mailbox**. Domain agents do not reference each other; they only know MaDKit
`AgentAddress`es obtained from role lookups (`getAgentsWithRole`) or from received messages
(`getSender()`).

### What the environment may and may not do

The environment holds authoritative physical state (positions, stocks, loads, bays, receipts)
and validates actions (arrival before loading/unloading, capacity, bays, non-negativity). It
exposes to each agent **only its own perception** (`perceive(TruckAgent self)`, etc.).
It does not decide allocations. Permissions come from the agents themselves through **gate
passes**: a neighbourhood that confirmed an assignment issues a loading pass for
(request, truck, version); a facility that confirmed a reservation issues an unloading pass.
The environment rejects loading or unloading without a valid pass — this prevents duplicate
collection and stops a stale message from reactivating cancelled work.

## 3. MaDKit features used

| MaDKit feature | Where |
|---|---|
| `Agent`, `SimuAgent` lifecycle (`onActivation`, `onEnd`), `launchAgent`, `killAgent` | all agents; `CleanLankaLauncher.onLaunchSimulatedAgents`, `onEnd` |
| Organisation: `createGroup`, `requestRole`, `getAgentsWithRole` | `CleanLankaAgent.joinRole`, broadcasts, probe test |
| Messaging: `sendWithRole`, `replyWithRole` (keeps `ConversationID`), `broadcastWithRole`, `nextMessage` (non-blocking mailbox) | `CleanLankaAgent` helpers |
| `Message` subclassing | `AclMessage extends madkit.kernel.Message` |
| `SimuLauncher` + `@EngineAgents` | `CleanLankaLauncher` (overrides `getCommunity()` → `CleanLanka`) |
| `TickBasedScheduler`, `Activator`/`MethodActivator`, priorities | `WasteScheduler`, `PhaseActivator` |
| `SchedulingMessage` RUN / STEP / PAUSE / SHUTDOWN | `SimulationSession` controls |
| `SimuEnvironment` | `WasteEnvironment` |
| `Viewer` (viewer activator calls `display()`) | `WasteViewer` |
| Headless kernel, `KernelAction.EXIT` | `SimulationSession` |
| Per-agent GUI: `FXAgentStage`, `FXOutputPane`, `AgentLogger` (optional) | `AgentWindows` (dashboard checkbox "MaDKit agent windows") |

### Groups and roles

```
Community "CleanLanka"
├── collection   : requester (N1..N4), collector (T1..T3)
├── processing   : transporter (T1..T3), recycler (RF), disposal_operator (WF)
├── monitoring   : observer (RECORDER, VIEWER), reporter (T1..T3, RF, WF)
├── ENGINE       : MaDKit engine group (LAUNCHER, SCHEDULER_ROLE, ENV, VIEWER, MODEL, WATCHER)
└── model        : MaDKit model group (ENV)
```

Application groups are distinct from the framework groups; no application message is ever sent
through `ENGINE`/`model`. A truck holds roles in three groups.

### Mailboxes and message eligibility

Agents are **not threaded**; the scheduler thread invokes one behaviour method per agent per
tick through activators. At its activation an agent drains its MaDKit mailbox with the
non-blocking `nextMessage()`, records receipt, and processes only **eligible** messages:

> a message stamped (tick *t*, phase *p*) is eligible for an agent acting in (tick *t′*, phase
> *p′*) iff *t* < *t′*, or *t* = *t′* and *p* < *p′*.

Non-eligible messages stay in a local buffer. Eligible messages are processed in a stable order
(tick, phase, sender id, message id). No agent ever blocks waiting for a reply.

### Scheduling: phases inside each tick

| # | Phase | Activator target | Work |
|---|---|---|---|
| 0 | ENV_BEGIN | `ENGINE/ENV.beginTick` | apply scenario + user commands, repairs, availability, bay restoration, **external waste generation** |
| 1 | NEIGHBOURHOODS | `collection/requester.neighbourhoodPhase` | observe, messages, tender/award/retry/reallocate |
| 2 | TRUCKS | `collection/collector.truckPhase` | observe, messages, bid/accept, slot negotiation, choose physical action |
| 3 | FACILITIES | `processing/recycler|disposal_operator.facilityPhase` | observe, messages, offers/confirmations, expiry, re-planning |
| 4 | PHYSICS | `ENGINE/ENV.physicsPhase` | execute and validate actions; facility admissions; travel, loading, unloading |
| 5 | MONITORING | `monitoring/observer.observePhase` | observers consume status broadcasts |
| 6 | RECORD | `ENGINE/ENV.recordPhase` | mass balance, metrics, world snapshot |
| 7 | VIEW | `ENGINE/VIEWER.display` | publish immutable frame to the UI |

Within a phase, `PhaseActivator` sorts agents by application id (stable order independent of
launch timing or MaDKit's internal counters).

## 4. Threads and the UI

* The simulation runs entirely on MaDKit's scheduler thread.
* The `WasteViewer` publishes an immutable `UiFrame` (snapshot + new message/event records) into a
  `ConcurrentLinkedQueue`; an `AnimationTimer` drains it on the JavaFX thread. The message feed
  (6 000 rows), event log (3 000) and graph buffer (3 000) are bounded.
* The UI never touches agent objects. Run/pause/step are MaDKit `SchedulingMessage`s handled by
  the scheduler **between** steps; disruptions are `UserCommand`s queued in the environment and
  applied in ENV_BEGIN of the next tick.
* The "delay per tick" only sleeps after a completed step; truck animation on the map is
  interpolation between snapshots. Neither affects decisions (`presentationSpeedDoesNotChangeResults`).
* Reset closes the old session on a worker thread (SHUTDOWN → scheduler `onEnd` kills the
  launcher, which kills every agent; then `KernelAction.EXIT`) and creates a new kernel. Frames
  from an old run are ignored by run id. Closing the window shuts the session down and exits.

## 5. Determinism

* **External workload** (`WorkloadPlan`) is precomputed from the seed with one
  `SplittableRandom` per neighbourhood. Agents never draw from it, so decisions cannot change
  future generation; paired runs share it exactly (`pairedRunsShareTheExternalWorkload`).
* Agents use no randomness; every choice has a deterministic tie-break (truck id, request id).
* All collections that are iterated are ordered (`TreeMap`, sorted lists).
* Repeated runs with the same configuration produce identical message traces, event logs and
  metric series (`sameSeedAndConfigurationGiveIdenticalRuns`).

## 6. A MaDKit 6.0.5 issue found and worked around

`madkit.kernel.Agent.isThreaded()` caches per-class results in a static, unsynchronised fastutil
`Reference2BooleanArrayMap`. Running two kernels back to back (reset, paired experiments) produced
an `ArrayIndexOutOfBoundsException` inside that map and a hung run. `MadkitCompat` pre-populates
the cache once, on one thread, for every agent class used, applying MaDKit's own rule; MaDKit then
only reads it. MaDKit itself is not modified.

### Optional classic MaDKit agent windows

With the dashboard option enabled, each application agent writes its sends, receipts,
stale/expired messages and decisions (with reasons) to its MaDKit `AgentLogger` at INFO level,
and `AgentWindows` opens one MaDKit `FXAgentStage` + `FXOutputPane` per agent (the components
behind `Agent.setupDefaultGUI()`). Two changes protect a running simulation: closing a window
hides it instead of killing the agent, and the MaDKit/Agent menu bar (kill, reload, launch, exit
kernel…) is replaced by a label. Log text is built only when the option is on, and logging never
influences decisions.

A second MaDKit 6.0.5 issue appeared here: `FXAgentStage` unregisters its agent only in
`close()`, which it schedules asynchronously when the agent ends, and the kernel's shutdown calls
`killAgent` on every agent still registered, which throws a `NullPointerException` for agents
that already ended. `SimulationSession.close()` therefore closes its agent windows synchronously
before sending `KernelAction.EXIT`.

## 7. Recording

`EventRecorder` assigns one run-wide sequence number to every `SimEvent` and `MessageRecord`.
Message records distinguish **SENT** (MaDKit return code SUCCESS), **SEND_FAILED** (other return
code), **RECEIVED** (taken from the receiver's mailbox), and the handling outcome **PROCESSED /
STALE / EXPIRED / NOT_UNDERSTOOD**. Per-tick `WorldSnapshot`s (trucks, neighbourhoods,
facilities, agent views, metrics, ledger) make replay possible without re-executing decisions.
