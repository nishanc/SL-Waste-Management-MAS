# Message protocol

## 1. FIPA-ACL message structure

Every application message is an `lk.cleanlanka.mas.acl.AclMessage`, a subclass of
`madkit.kernel.Message`. MaDKit therefore addresses, delivers and correlates it (sender and
receiver `AgentAddress`, `ConversationID` preserved by `replyWithRole`). On top of that it
carries all parameters of the **FIPA ACL Message Structure Specification (SC00061G)**:

| FIPA parameter | Value in CleanLanka |
|---|---|
| `performative` | one of the 22 FIPA communicative acts (SC00037J), constrained per message type |
| `sender` / `receiver` | agent identifiers `T1@CleanLanka`, with MaDKit address `madkit://CleanLanka/collection/collector` |
| `reply-to` | supported (not used by default) |
| `content` | structured record rendered as JSON (`acl/Content.java`) |
| `language` | `JSON` |
| `encoding` | `UTF-8` |
| `ontology` | `cleanlanka-waste-v1` |
| `protocol` | `cleanlanka-collection-contract-net`, `fipa-contract-net` (facility slots), `cleanlanka-status-inform` |
| `conversation-id` | request id (`N1-R002`) or slot conversation id (`T1-S003`) |
| `reply-with` / `in-reply-to` | set on calls that expect answers; answers echo them |
| `reply-by` | protocol deadline: simulation tick encoded as FIPA DateTime (tick 0 = 2026-01-05 06:00) |
| user-defined `X-…` | `X-message-id`, `X-message-type`, `X-tick`, `X-phase`, `X-request-id`, `X-revision`, `X-assignment-version` |

The builder rejects malformed messages (missing performative/sender/receiver/content/
conversation-id, a performative the type does not allow, a `cfp`/`propose` without `reply-by`).
`toFipaString()` produces the FIPA ACL string encoding (SC00070I), shown in the dashboard's
message detail and stored in `messages.csv` / `run.json` for every send.

**Scope of compliance.** The message structure and performatives follow FIPA; the content
language is JSON rather than FIPA-SL, transport is MaDKit (not a FIPA MTP), and there is no FIPA
AMS/DF platform (a local naming service maps MaDKit addresses to agent names). The collection
protocol is FIPA Contract Net **plus an explicit confirmation round** (see §3).

## 2. Message types

| Type | Performative(s) | From → To | Content |
|---|---|---|---|
| COLLECTION_REQUEST | `cfp` | neighbourhood → **all collectors** (role broadcast) | stock by type, urgency, service window, bid deadline, reallocation flag |
| BID | `propose` | truck → neighbourhood | ETA tick, collectable kg by type, queued jobs, extra km, valid-until |
| DECLINE | `refuse` | truck → neighbourhood; facility → truck | reason (BROKEN, UNAVAILABLE, BUSY, LATE, NO_CAPACITY, FIXED_PLAN, CAPACITY_EXHAUSTED, TYPE_NOT_ACCEPTED, NO_BAY_TIME) |
| AWARD | `accept-proposal` | neighbourhood → truck | truck, bid ETA, accept-by, score |
| BID_REJECTED * | `reject-proposal` | neighbourhood → losing bidders | reason, winner |
| ACCEPT | `agree` | truck → neighbourhood | ETA, queue position |
| REJECT | `refuse` | truck → neighbourhood | NO_MATCHING_BID, BID_EXPIRED, NOT_OPERATIONAL, BUSY, NO_LONGER_FEASIBLE, ETA_DEGRADED |
| CANCEL | `cancel` (requester withdraws) / `failure` (truck can no longer perform) | both directions | reason, kg collected before the cancel |
| STATUS_UPDATE | `inform` | truck → neighbourhood (EN_ROUTE, ETA_REVISED, CANCEL_ACK, CANCEL_REFUSED_LOADING); truck/facility → observers (BROKEN, REPAIRED, BAYS_CHANGED) | state, ETA, node, detail |
| COMPLETE | `inform` | truck → neighbourhood | kg collected / left, start–end tick, partial flag + reason |
| FACILITY_SLOT_REQUEST | `cfp` | truck → all facilities of the waste type (role broadcast) | type, kg, earliest arrival |
| FACILITY_SLOT_OFFER | `propose` | facility → truck | reservation id, bay, start–end, kg (may be partial), expires-at |
| FACILITY_SLOT_ACCEPT | `accept-proposal` | truck → facility | reservation id |
| FACILITY_SLOT_CONFIRM | `confirm` | facility → truck | reservation id, bay, start–end, kg (also re-sent when re-timed) |
| FACILITY_SLOT_CANCEL | `cancel` (truck releases) / `reject-proposal` (truck declines an offer) / `failure` (facility cannot honour: OFFER_EXPIRED, NO_SHOW, BAY_REDUCTION) | both directions | reservation id, reason |
| NOT_UNDERSTOOD * | `not-understood` | any → sender | original type/performative, reason |

\* additions required for FIPA conformance (reject-proposal to losers in Contract Net; FIPA's
rule that an uninterpretable message is answered with not-understood).

## 3. Collection: contract net with confirmation

```mermaid
sequenceDiagram
    participant N as Neighbourhood (requester)
    participant T1 as Truck T1 (collector)
    participant T2 as Truck T2 (collector)
    participant E as Environment
    N->>T1: COLLECTION_REQUEST (cfp, reply-by t+1)
    N->>T2: COLLECTION_REQUEST (cfp)
    T1->>N: BID (propose: ETA, kg, valid-until)
    T2->>N: DECLINE (refuse: LATE)
    Note over N: t+1: score bids, lowest wins (tie: truck id)
    N->>T1: AWARD (accept-proposal, v1, accept-by t+3)
    Note over T1: re-check feasibility with CURRENT commitments
    T1->>N: ACCEPT (agree, ETA)
    N->>E: issue loading pass (request, T1, v1)
    N->>T2: BID_REJECTED (reject-proposal) [to other bidders]
    T1->>N: STATUS_UPDATE (inform EN_ROUTE, ETA)
    T1->>E: StartLoading(request, v1) — validated against the pass
    T1->>N: COMPLETE (inform: collected / left / partial)
```

**Bid evaluation policy (neighbourhood, local):**
`score = (ETA − now) × urgencyWeight + 40 × (1 − coverage) + 4 × queuedJobs`,
`coverage = min(1, collectable / requested)`, urgency weights NORMAL 1.0, HIGH 1.5, URGENT 2.5.
Lowest score wins; ties by truck id.

**Bidding rule (truck, local):** the truck simulates its own plan (current activity, confirmed
unloading reservations, queued jobs, unloading detours when a job would not fit) to estimate the
arrival tick and collectable quantity. It declines if broken/unavailable, already holds
`maxCommitments` jobs, cannot arrive before the service-window end, or could take less than
`minUsefulCollectKg`. Urgent requests are evaluated as if inserted at the front of its queue.

**Avoiding double booking.**
1. A bid is **not** a commitment: trucks may hold several outstanding bids.
2. On AWARD the truck re-checks with its *current* commitments and refuses with
   `BUSY`, `NO_LONGER_FEASIBLE`, `BID_EXPIRED` or **`ETA_DEGRADED`** (re-checked ETA more than
   10 minutes later than the bid ETA — typical when two neighbourhoods award the same truck in the
   same tick). The neighbourhood then awards the next valid bid from its reserve list or
   re-tenders.
3. An assignment exists only after ACCEPT; only then is the loading pass issued.
4. If no ACCEPT arrives by `accept-by`, the neighbourhood sends CANCEL (so a late acceptance
   cannot leave a ghost commitment) and moves on.
5. One loading point per neighbourhood and a single-use pass per (request, version) make
   duplicate collection physically impossible.

## 4. Facility slots: FIPA contract net

```mermaid
sequenceDiagram
    participant T as Truck (transporter)
    participant F as Facility (recycler / disposal_operator)
    participant E as Environment
    T->>F: FACILITY_SLOT_REQUEST (cfp, type, kg, earliest arrival)
    F->>T: FACILITY_SLOT_OFFER (propose, bay/start, kg, expires t+2)  [holds capacity]
    T->>F: FACILITY_SLOT_ACCEPT (accept-proposal)
    F->>E: issue unloading pass
    F->>T: FACILITY_SLOT_CONFIRM (confirm)
    T->>E: JoinQueue(reservation) at the facility node
    Note over E: admission when a bay is free (order: slot start, arrival, truck id); unloading takes the configured minutes, transfer is atomic
```

* Offered **and** confirmed quantities both count against the facility's remaining receiving
  capacity, so it is never over-committed; the environment re-validates capacity at admission
  and at transfer.
* An ACCEPT after the offer's expiry is answered with `FACILITY_SLOT_CANCEL (failure,
  OFFER_EXPIRED)` and recorded as **EXPIRED**; the offer never becomes a reservation
  (`StaleAndExpiryTest`).
* A confirmed truck that has not arrived `facilityNoShowGraceTicks` after its start is withdrawn
  (`failure, NO_SHOW`).
* On a bay reduction the facility re-slots confirmed reservations of trucks not yet present:
  re-timed ones get a new FACILITY_SLOT_CONFIRM, the others `failure, BAY_REDUCTION` and the
  truck renegotiates. Unloadings in progress are never interrupted.

## 5. State transitions

### Neighbourhood request

```mermaid
stateDiagram-v2
    [*] --> OPEN: stock ≥ threshold or urgent call / cfp rev r
    OPEN --> AWARDING: bid deadline, best bid → AWARD
    OPEN --> WAIT_RETRY: no valid bid (retries ≤ max)
    WAIT_RETRY --> OPEN: backoff elapsed / cfp rev r+1
    OPEN --> UNSERVED: retries > max or window closed
    WAIT_RETRY --> UNSERVED: window closed
    AWARDING --> CONFIRMED: ACCEPT (version matches, before deadline) / issue pass
    AWARDING --> AWARDING: REJECT or timeout → next reserve bid
    AWARDING --> WAIT_RETRY: no reserve bid left
    CONFIRMED --> IN_SERVICE: loading observed
    CONFIRMED --> OPEN: truck CANCEL (failure) / re-tender rev r+1
    CONFIRMED --> CONFIRMED: reallocation round (urgent / late ETA) → keep or switch via ACCEPT + CANCEL
    IN_SERVICE --> COMPLETED: COMPLETE, remainder < threshold
    IN_SERVICE --> PARTIAL: COMPLETE with remainder ≥ threshold, or interruption
    PARTIAL --> [*]: remainder becomes a new request when needed
    COMPLETED --> [*]
    UNSERVED --> [*]: cooldown, then new requests allowed
```

### Truck commitment

`bid (not a commitment)` → AWARD + re-check → `confirmed (queued)` → `active (loading)` →
COMPLETE. Exits: CANCEL from the neighbourhood with the matching version (refused with
`CANCEL_REFUSED_LOADING` while loading), loading pass found invalid by the environment (dropped),
breakdown (CANCEL/failure sent for every commitment, with the kg already collected).

### Facility reservation

`OFFERED` (expires) → `CONFIRMED` (pass issued) → `IN_PROGRESS` (admitted) → `DONE`.
Exits: `EXPIRED` (not accepted in time), `CANCELLED` (truck cancel, breakdown, no-show, bay
reduction, queue rejection).

## 6. Deadlines, retries and stale messages (simulation time only)

| Parameter (`protocol` in the scenario JSON) | Default |
|---|---|
| bid window | 1 tick |
| accept window | 2 ticks |
| offer validity | 2 ticks |
| max retries / backoff | 3 / 2 ticks |
| cooldown after UNSERVED | 10 ticks |
| urgent maximum wait | 20 min |
| reallocation minimum gain / max reallocations | 5 min / 2 |
| facility no-show grace | 10 ticks |

Stale rules: a message whose request id, revision or assignment version does not match the
receiver's current state, or which refers to a closed negotiation, is recorded **STALE** and has
no effect; one that arrives after its `reply-by`/expiry is recorded **EXPIRED**. Passes are
single-use and versioned, so a stale ACCEPT/AWARD can never re-enable a cancelled collection.

## 7. Disruptions

* **Breakdown** (`UserCommand.Breakdown`, applied in ENV_BEGIN): the truck stops where it is
  (mid-road if moving), an ongoing loading ends as *interrupted* (collected kg stay on the truck,
  the rest stays at the site and both amounts are recorded), an unloading is aborted (waste stays
  on the truck), a queue place is lost. The truck agent perceives the breakdown and sends
  CANCEL (`failure`) for every commitment, FACILITY_SLOT_CANCEL for every reservation, and a
  STATUS_UPDATE to the observers; it declines all calls while broken. Neighbourhoods re-tender
  (or open a new request for the remainder after a partial collection); other trucks bid
  independently. After the repair time the truck resumes with its existing load.
* **Urgent request**: kg are added to the neighbourhood (ledger `added`) and its urgency becomes
  URGENT. With no request it opens one; with a confirmed assignment whose ETA misses
  `now + urgentMaxWaitMinutes` it starts a **reallocation round** (cfp with `reallocation=true`);
  it switches trucks only after the new truck's ACCEPT, then sends CANCEL to the old one — never
  while the old truck is already loading.
* **Facility bays**: available bays drop for a duration; see §4.
