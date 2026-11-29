# Lesson 3 — The agents: who they are, what they know, how they decide

Previous: [Lesson 2 — Your first simulation](LESSON_02_FIRST_SIMULATION.md)

In Lesson 2 you watched T1 refuse three awards with `ETA_DEGRADED`. This lesson explains
*who* made that decision, *what it knew* when it decided, and the code that did it.

---

## 1. What makes something an "agent" here

In this project, an agent is a real **MaDKit agent**: a Java object that MaDKit launches and
manages. Every agent has four properties:

| Property | What it means here |
|---|---|
| **Private state** | Its fields (commitments, bids, reservations…). No other agent can read them. |
| **A mailbox** | MaDKit delivers messages into it; the agent reads them when it is its turn. |
| **Roles** | It joins groups and plays roles, and other agents find it by role, not by name. |
| **Autonomy** | It decides what to do from its own observations and the messages it received. Nobody tells it what to do. |

All three domain agents (neighbourhood, truck, facility) extend one base class,
[CleanLankaAgent.java](src/main/java/lk/cleanlanka/mas/agents/CleanLankaAgent.java), which
extends MaDKit's `SimuAgent`.

### Every agent's turn has the same shape

Once per simulated minute, the scheduler activates each agent in its phase. The truck's turn,
[TruckAgent.truckPhase()](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L178), shows
the pattern:

```java
public void truckPhase() {
    p = env().perceive(this);                 // 1. OBSERVE: my own physical state only
    for (PhysicalEvent e : p.events()) {      //    e.g. "you arrived", "loading finished"
        onPhysical(e);
    }
    for (AclMessage m : takeEligibleMessages()) {   // 2. READ MAIL: messages I may process now
        handle(m);                                  //    (bid, accept, reject, ...)
    }
    manageSlotNegotiations();                 // 3. DECIDE: unloading negotiations
    decideAction();                           // 4. ACT: one physical intent (drive, load, queue)
}
```

So every turn runs **observe → read mail → decide → act**. Neighbourhoods
([neighbourhoodPhase](src/main/java/lk/cleanlanka/mas/agents/NeighbourhoodAgent.java#L145))
and facilities ([facilityPhase](src/main/java/lk/cleanlanka/mas/agents/FacilityAgent.java#L120))
follow the same shape.

Two details of the mailbox step, both in
[takeEligibleMessages()](src/main/java/lk/cleanlanka/mas/agents/CleanLankaAgent.java#L106):

- It uses MaDKit's **non-blocking** `nextMessage()`. An agent never waits for a reply; if the
  answer hasn't arrived yet, it checks again next minute.
- It sorts the messages (tick, phase, sender ID, message ID). This is the sort that made N1's
  award come first in Lesson 2.

---

## 2. The organisation: groups and roles

Agents don't address each other by name. They join **groups** and play **roles** inside them,
and messages are sent *to a role*. This is MaDKit's AGR model (Agent / Group / Role).

```
Community "CleanLanka"
├── collection   requester : N1 N2 N3 N4          collector  : T1 T2 T3
├── processing   transporter : T1 T2 T3           recycler   : RF     disposal_operator : WF
└── monitoring   observer  : RECORDER, VIEWER     reporter   : T1 T2 T3 RF WF
```

A truck plays roles in **three** groups. Each agent joins its groups when it is launched, in
its `setupRoles()` method:

```java
// TruckAgent.setupRoles()
joinRole(COLLECTION, COLLECTOR);     // so neighbourhoods' calls for proposals reach me
joinRole(PROCESSING, TRANSPORTER);   // so I can negotiate with facilities
joinRole(MONITORING, REPORTER);      // so I can broadcast my status to observers
```

**Why roles instead of names?** When N1 asks for collection, it doesn't know (or care) which
trucks exist. It broadcasts to "whoever currently plays *collector*":

```java
broadcastToRole(b, COLLECTION, COLLECTOR, REQUESTER);   // NeighbourhoodAgent.tender()
```

You could add a fourth truck to the scenario file and N1 would reach it without any code
change. That loose coupling is the point of the organisational model.
([broadcastToRole](src/main/java/lk/cleanlanka/mas/agents/CleanLankaAgent.java#L193) wraps
MaDKit's `getAgentsWithRole` + `broadcastWithRole`.)

---

## 3. The agents, one by one

### Neighbourhood (`NeighbourhoodAgent`): the *customer*

| | |
|---|---|
| **Goal** | Timely collection, no overflow |
| **Knows** | Its own stock (observed each minute), its threshold, urgency and service window, the bids/declines/status messages it received |
| **Doesn't know** | Where the trucks are, what else they have promised |
| **Decides** | When to ask for collection; which bid wins; when to retry; when to give up (UNSERVED); whether an urgent call justifies switching trucks |
| **Key code** | [decideRequest](src/main/java/lk/cleanlanka/mas/agents/NeighbourhoodAgent.java#L512), [evaluateBids](src/main/java/lk/cleanlanka/mas/agents/NeighbourhoodAgent.java#L572), [score](src/main/java/lk/cleanlanka/mas/agents/NeighbourhoodAgent.java#L324), [considerReallocation](src/main/java/lk/cleanlanka/mas/agents/NeighbourhoodAgent.java#L490) |

Its bid-choosing policy is a small, documented formula. Lowest score wins:

```java
private double score(Content.Bid bid) {
    double requested = Math.max(1, current.requested.total());
    double coverage  = Math.min(1, (bid.collectableRecyclableKg() + bid.collectableResidualKg()) / requested);
    double weight    = current.urgent ? Urgency.URGENT.weight : urgency.weight;   // 1.0 / 1.5 / 2.5
    return (bid.etaTick() - tick()) * weight      // how long until the truck arrives
         + 40 * (1 - coverage)                     // penalty if it can't take everything
         + 4 * bid.queuedCommitments();            // penalty if it's already busy
}
```

**Check it against Lesson 2:** at tick 1, T1's bid to N1 had ETA 9, full coverage and an
empty queue. N1 is a HIGH-urgency market (weight 1.5), so its score is (9 − 1) × 1.5 + 0 + 0 =
**12**. N2 is NORMAL (weight 1.0): (9 − 1) × 1.0 = **8**. Those are exactly the scores you
saw in the feed.

### Truck (`TruckAgent`): the *contractor*

| | |
|---|---|
| **Goal** | Feasible collections, reasonable travel and workload |
| **Knows** | Its own position, load, status, commitments, reservations and outstanding bids; the shared road map; public facility locations and unloading times |
| **Doesn't know** | Other trucks' plans, positions or bids; the neighbourhoods' current stock (except what a request tells it) |
| **Decides** | Whether to bid or decline; whether to accept an award; the order of its jobs; when and where to unload; what to do physically each minute; how to react to a breakdown |
| **Key code** | [onCallForProposals](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L348), [onAward](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L403), [estimate](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L807) / [project](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L828), [unloadReason](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L654), [decideAction](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L717), [onBreakdown](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L274) |

A truck's most important ability is **simulating its own future**. `project()` takes its
current state and walks through its plan: finish the current activity → drive to each job →
2 minutes setup → load at 150 kg/min → insert an unloading detour if a job won't fit. The
result is "I would arrive at tick X and could take Y kg". Every bid, every decline and every
re-check uses this private projection.

### Facility (`FacilityAgent`): the *gatekeeper of a scarce resource*

| | |
|---|---|
| **Goal** | A feasible unloading schedule within capacity and bays |
| **Knows** | Its own bays (including disruptions), receipts, reservations, and which trucks are physically waiting at its gate |
| **Doesn't know** | Trucks' plans or loads beyond what a request states |
| **Decides** | Whether to offer a slot (or refuse); which bay and start time; when an offer expires; confirming; withdrawing no-shows; re-planning after a bay reduction |
| **Key code** | [onSlotRequest](src/main/java/lk/cleanlanka/mas/agents/FacilityAgent.java#L185), [findSlot](src/main/java/lk/cleanlanka/mas/agents/FacilityAgent.java#L362) |

The facility counts **offered and confirmed** quantities against its remaining capacity. It
therefore never promises more than it can take, even if several trucks ask at once.

### Two monitoring agents

- **EventRecorder** (`monitoring/observer`): receives the trucks' and facilities' status
  broadcasts and records the run. It never decides anything.
- **WasteViewer**: a MaDKit `Viewer` that publishes a picture of each minute to the dashboard.

### Two engine components that are *not* decision-makers

- **WasteEnvironment**: the physical world. It moves trucks, transfers waste, counts bays and
  checks every action. It never assigns work.
- **WasteScheduler**: the clock. It advances time and activates the phases in order.

---

## 4. Private knowledge and the environment

Agents learn about the physical world **only through their own perception**:

```java
public TruckPerception perceive(TruckAgent self)               // WasteEnvironment
public NeighbourhoodPerception perceive(NeighbourhoodAgent self)
public FacilityPerception perceive(FacilityAgent self)
```

A truck gets its own position and load, nothing about T2 or T3. If it wants to know
something about another agent, it has to **ask by message**.

The environment does *validate* actions, and agents grant permissions through **gate passes**:

1. When N1 confirms T1, N1 issues a loading pass `(request N1-R001, truck T1, version 1)`
   ([issueCollectionPass](src/main/java/lk/cleanlanka/mas/sim/WasteEnvironment.java#L434)).
2. When T1 arrives and tries to load, the environment checks for that pass
   ([StartLoading validation](src/main/java/lk/cleanlanka/mas/sim/WasteEnvironment.java#L545)).
   No valid pass means `NO_VALID_PASS`, and the truck drops the job.

So the *decision* belongs to the neighbourhood, and the environment only enforces it. This is
also what stops a stale or cancelled assignment from ever turning into a real collection.

---

## 5. Deep dive: how T1 decided `ETA_DEGRADED`

Here is the real code, [TruckAgent.onAward](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java#L403),
simplified slightly:

```java
private void onAward(AclMessage m) {
    BidRecord br = bids.remove(m.requestId());           // my bid for this request
    if (br == null || br.revision() != m.revision()) {   // award for an old round?
        reject(m, "NO_MATCHING_BID", ...); return;
    }
    if (tick() > br.validUntil()) { reject(m, "BID_EXPIRED", ...); return; }
    if (!operational())          { reject(m, "NOT_OPERATIONAL", ...); return; }
    ...
    if (commitments.size() >= cfg.maxCommitments()) { reject(m, "BUSY", ...); return; }

    Arrival a = estimate(m.requestId(), br.node(), br.expR(), br.expS(), br.urgent());  // RE-PLAN NOW
    if (a.tick() > br.windowEnd()) { reject(m, "NO_LONGER_FEASIBLE", ...); return; }
    if (a.tick() > br.eta() + ETA_DEGRADATION_TOLERANCE) {          // tolerance = 10 minutes
        reject(m, "ETA_DEGRADED", "bid ETA " + br.eta() + " but ETA is now " + a.tick() + ...);
        return;
    }
    commitments.add(new Commitment(...));                // only now does it become a commitment
    acceptAward(m, c, "re-check passed: ...");
}
```

Think of it as a **checklist**. Each line is one reason to say no, and only an award that
passes every check becomes a commitment.

### Replaying tick 1 with real numbers

T1 handles the four awards in sorted order (N1, N2, N3, N4):

**Award from N1.** T1's plan is empty. Depot → N1 is 5.0 km at 0.6 km/min = 9 minutes, so it
arrives at tick 10. Every check passes, so it **ACCEPTs**. Its plan is now *[N1]*.

**Award from N2.** `estimate()` now simulates *[N1, then N2]*:

| Step | Minutes | Clock |
|---|---|---|
| now | | 1 |
| drive depot → N1 (5.0 km) | 9 | 10 |
| setup at N1 | 2 | 12 |
| load about 1,330 kg at 150 kg/min | 9 | 21 |
| drive N1 → N2 (3.0 km) | 5 | **26** |

Bid ETA was 9 and the tolerance is 10, so the limit is 19. Since 26 > 19, T1 **REJECTs
with ETA_DEGRADED**.

**Award from N3.** After N1 the route to N3 is N1 → J1 → Depot → J2 → N3 = 10.2 km, which
takes 17 minutes. 21 + 17 = **38** > 19, so REJECT.

**Award from N4.** Arrival **33** > 13 + 10, so REJECT.

These are exactly the numbers 26, 38 and 33 that you saw in the message feed.

### Why the rule exists

Without this check, T1 would accept every award (it is still feasible to arrive before the
window closes at 110–120). T1 would then hoard four jobs while T2 and T3 sit idle, and N4
would wait over half an hour. The first version of this project had exactly that flaw. The
rule says: *"my bid promised ~9 minutes; if I can now only offer 26, that's no longer what you
accepted, so pick someone else."* That's what makes the cascade in Lesson 2 spread the work
across all three trucks.

---

## 6. Every decision records its reason

Whenever an agent decides something, it calls
[decide(action, reason)](src/main/java/lk/cleanlanka/mas/agents/CleanLankaAgent.java#L222):

```java
decide("reject award " + m.requestId(), reason + " - " + detail);
```

The reason is computed from the agent's actual data at that moment. It goes into the agent's
own decision history (shown in the **Agent inspector**) and into the event log
(`DECISION` events in `events.csv`). That's how the dashboard can show "because
ETA_DEGRADED: bid ETA 9 but ETA is now 26" without any fabricated text.

---

## 7. Try it yourself

### Exercise A: read the agents' minds

1. Run preset B, seed 42, and **Step** to tick 2.
2. In **Agent inspector**, compare T1, T2 and T3. Each decision line has a *because* reason.
   Find where T2 accepts N2 and rejects N3.
3. Select **N4**. Read its commitments list: it shows the bids it currently holds and their
   scores.

### Exercise B: switch off the re-check (an experiment)

1. Open [TruckAgent.java](src/main/java/lk/cleanlanka/mas/agents/TruckAgent.java) and change
   ```java
   public static final int ETA_DEGRADATION_TOLERANCE = 10;
   ```
   to `1000` (in effect disabling the rule).
2. **Predict:** how many jobs will T1 accept at tick 1? What happens to N4's waiting time?
3. Run headless and compare:
   ```powershell
   .\run.ps1 headless -AppArgs "--preset B"
   ```
   Look at *requests … mean wait* and *truck x nbhd* in the summary, and at `requests.csv` in
   the exported folder.
4. **Change it back to `10`** afterwards. Some automated tests rely on this rule, and
   `.\run.ps1 build` would tell you so.

### Exercise C: who knows what?

Find `perceive(TruckAgent self)` in
[WasteEnvironment.java](src/main/java/lk/cleanlanka/mas/sim/WasteEnvironment.java#L405) and
list every field a truck can observe. Is there any way for T1 to learn T2's position without
a message?

---

## Check your understanding

1. A truck has three outstanding bids. Has it promised anything to anyone? Why does that
   matter?
2. N2 received bids from T1 (ETA 30, can take everything, 1 job queued) and T3 (ETA 25, can
   take only half, 0 jobs queued). N2 is NORMAL urgency and it is now tick 10. Which truck
   wins? Use the score formula.
3. Why does N1 broadcast to the *collector role* rather than sending to T1, T2 and T3 by
   name?
4. The environment can see everything. Why is it not cheating that it rejects T1's loading
   attempt with `NO_VALID_PASS`?

---

Next lesson (to come): the **protocol in time**. How a single minute is split into phases,
the message-eligibility rule, and how deadlines, revisions and versions keep conversations
from getting mixed up.
