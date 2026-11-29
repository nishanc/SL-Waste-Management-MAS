# Demonstration guide (5–7 minutes)

Preparation (before the audience arrives): open a terminal in the project folder with JDK 25 on
`JAVA_HOME`, run `.\gradlew.bat run`, and wait for the dashboard (window opens maximised; the
status line says "New run ready"). Optionally run
`.\gradlew.bat runHeadless '--args=--compare all'` beforehand so exported runs exist for replay.

## Script

| Time | Action in the dashboard | What to say / point at |
|---|---|---|
| 0:00 – 0:45 | Show the **Map & communication** tab. Point at N1–N4, T1–T3 at the depot, RF and WF, legend. | Fictional council; 4 neighbourhood agents, 3 truck agents, 2 facility agents, all real MaDKit agents in community `CleanLanka` (groups collection / processing / monitoring). One tick = one minute. |
| 0:45 – 1:45 | Preset **B – Coordinated MAS**, seed 42, **New run / Reset**. Press **Step** 3 times. Open **Message feed**, filter *Conversation* = `N1-R001`. Select the COLLECTION_REQUEST row, then BID, AWARD, ACCEPT. | Contract net: cfp broadcast to the collector role, trucks bid with their own ETA estimates, N1 awards using its documented score, the truck re-checks and agrees. The detail pane shows the **FIPA-ACL** form (performative, conversation-id, reply-by…) and the JSON content. SENT / RECEIVED / PROCESSED are separate records. |
| 1:45 – 2:30 | Set the delay slider to ~150 ms and press **Start**. Watch the map and the communication graph; click **T1** on the map; open **Agent inspector**. | Autonomy: each truck decides its own route and when to unload; arrows are actual messages (bold = this tick). Inspector shows roles in three groups, local observations, commitments, and **decisions with the reasons computed by the agent**. |
| 2:30 – 3:45 | Around tick 40–80 select **T2** in *Truck breakdown*, 30 min, **Break down truck**. Watch: T2 red with ✗; feed filtered by type CANCEL; then the re-tender; in the Event log look for LOADING_INTERRUPTED / ASSIGNMENT_CANCELLED / REQUEST_REOPENED / ASSIGNMENT_CONFIRMED. | Adaptation: the broken truck keeps its load, reports `CANCEL` with performative *failure*, declines new work; neighbourhoods re-open work; **other trucks negotiate the replacement** — nothing is reassigned centrally. If loading was interrupted, collected and uncollected kg are reported separately. |
| 3:45 – 4:30 | *Urgent collection request*: choose N3, +400 / +600 kg, **Raise urgent request**. | Added waste enters the mass-balance ledger (status bar error stays 0.0000 kg). N3 becomes URGENT (red dashed ring); it tenders or runs a reallocation round; reassignment only via ACCEPT + CANCEL. |
| 4:30 – 5:00 | *Facility disruption*: WF, 1 bay, 40 min, **Apply bay reduction**. **Pause**, show WF "bays x/1 (of 2)" and the queue label. | Competition for a limited resource; unloadings in progress are not interrupted; the facility re-times or withdraws reservations by message. Pause happens at a tick boundary. |
| 5:00 – 5:45 | **Metrics** tab. | Collected by type, delivered per facility (receipt ≠ proof of recycling), uncollected/overflow, waiting and outstanding requests, travel, utilisation, queues. |
| 5:45 – 6:45 | **Experiments** tab: pair *Sensitivity to initial conditions (B vs E)*, **Run paired experiment** (~3 s). | Same workload and seed; only T1 starts one tick later. Assignments and routes diverge from the first minute (table + charts on identical axes) while totals stay close. Read the caveat: divergence is not proof of chaos. Optionally run *A vs B* to show +22 % collection vs the fixed plan. |
| 6:45 – 7:00 | **Export JSON + CSV**, then **Open replay…** on the exported `run.json`; drag the slider. | Recorded run replayed from snapshots, clearly labelled REPLAY; no decision is re-executed. |

## MAS feature → observable demonstration

| MAS feature | Where it is observable | Evidence in traces / tests |
|---|---|---|
| Agent autonomy | Inspector "RECENT DECISIONS … because …"; trucks choose routes/unloading themselves | `DECISION` events; trucks decline LATE/BUSY on their own estimates |
| Communication | Message feed (FIPA-ACL detail), communication graph arrows | SENT/RECEIVED/PROCESSED records; `everySuccessfulSendIsReceivedByEachReceiver` |
| Organisation (groups/roles) | Inspector ROLES; graph columns by role | `rolesAndGroupsAreRegisteredInMadkit` |
| Coordination & negotiation | Conversation filter on a request: cfp → propose → accept-proposal → agree → inform | `normalNegotiationFollowsCfpBidAwardAcceptComplete` |
| Competition for limited resources | Several trucks bid for one request; trucks compete for the single RF bay and WF bays (queue label) | BID_REJECTED to losers; facility offers/refusals; `facilityNeverExceedsReceivingCapacityWhenCapacityIsScarce` |
| Conflict resolution (double booking) | REJECT `ETA_DEGRADED` / `BUSY` rows followed by an AWARD to another truck | `conflictingAwardsAreRevalidatedByTheTruck`, `etaDegradedAwardsFallBackToTheNextBid` |
| Cooperation | Trucks take over the broken truck's work; facilities re-plan reservations | `breakdownKeepsOnboardWasteAndOtherTrucksTakeOverByNegotiation` |
| Adaptation – breakdown | Breakdown button / preset C | LOADING_INTERRUPTED with collected vs left; CANCEL (failure); re-tender; replacement confirmed |
| Adaptation – urgent job | Urgent button / preset D | URGENT_WASTE_ADDED; urgent request served (N3 14 min earlier in D) |
| Adaptation – facility disruption | Bay reduction button / preset F | FACILITY_BAYS_CHANGED, re-timed confirmations, queue |
| Robust protocol (deadlines, expiry, stale) | Feed status filter STALE / EXPIRED | `expiredOfferCannotBeAcceptedAndStaleMessagesAreDiscarded` |
| Sensitivity to initial conditions | Experiments tab, pair B vs E | `docs/results/compare-SENSITIVITY-seed42.txt` |
| Emergent patterns (investigated, not scripted) | "Candidate patterns" in the experiment report | `PatternAnalysis`; results discussed honestly in EXPERIMENTS.md |
| Data integrity | Status bar mass-balance error; metrics | `massIsConservedAndCapacitiesRespectedInAllPresets` |
| Reproducibility | Same seed → same run; replay | `sameSeedAndConfigurationGiveIdenticalRuns`, `savedRunReplaysWithoutReexecution` |
