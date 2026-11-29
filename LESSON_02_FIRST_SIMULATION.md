# Lesson 2 — Hands-on lab: your first simulation, minute by minute

The simulation is **deterministic**: the same preset and seed always produce exactly the
same run. So this guide can tell you what you *should* see at each step. If your screen
matches, you know you are reading it correctly.

Previous: [Lesson 1 — The domain](LESSON_01_DOMAIN.md)

---

## Part 0: Launch and set up

1. Open PowerShell and run:
   ```powershell
   cd D:\CleanLankaMAS
   .\run.ps1
   ```
   The first launch takes 20–40 seconds while Gradle compiles. The dashboard then opens
   maximised. (If scripts are blocked, use `.\run.cmd` instead.)

2. In the toolbar, set **Scenario** = `default-council.json`, **Preset** =
   `B - Coordinated MAS`, **Seed** = `42`, then click **New run / Reset**. The status text
   on the left should read *"New run ready (COORDINATED, seed 42)"*.

3. Look at the **Map & communication** tab:
   - **Left:** the map. Depot, the four neighbourhood circles, RF and WF on the right.
   - **Right:** the communication graph. Neighbourhoods in the left column, trucks in the
     middle, facilities on the right.

> **Message feed tip:** each message appears several times: **SENT** (the sender handed it to
> MaDKit), **RECEIVED** (the receiver took it out of its mailbox) and **PROCESSED** (what the
> receiver did with it). Tick **"sends only"** to see just the conversation.

> **Zoom tip:**
> - **Map and communication graph:** pinch (or Ctrl+scroll) to zoom, two-finger scroll or
>   drag to pan, double-click to reset.
> - **Message feed, Agent inspector and Event log:** pinch, Ctrl+scroll or Ctrl+= / Ctrl+- /
>   Ctrl+0 to change the text size.

---

## Part 1: Minute 0. Everyone asks for collection (press **Step** once)

**What happens:**
1. All four neighbourhoods start with more than 40% of their storage full, so each opens a
   request.
2. Each request is a **call for proposals** (`cfp`) broadcast to all three trucks.
3. Every truck computes its own estimate and sends back a **bid** (`propose`).

That is 4 requests and 12 bids.

**Do this:**
1. Open **Message feed** and tick **sends only**. You see 16 rows, all at tick 0.
2. Type `N1-R001` in **Conversation**. You now see one request and the three bids that
   answer it.
3. Click the `COLLECTION_REQUEST` row. The bottom panel shows the actual **FIPA-ACL message**
   (`(cfp :sender … :receiver (set T1 T2 T3) :conversation-id N1-R001 :reply-by …)`) and its
   JSON content: *R 534 / W 792 kg, HIGH urgency, bids by tick 1*.
4. Click a `BID` row. T1 says: *"ETA 9, can take everything, queue 0, 5.0 km"*.

**Why it matters:** the request went out and the bids came back *in the same minute*.
Neighbourhoods act first in each tick and trucks act after them, so trucks can read requests
sent earlier in the same minute. This fixed phase order is what makes every run
reproducible.

---

## Part 2: Minute 1. Everyone wants the same truck (press **Step** once)

This is the most instructive minute of the run.

The three trucks sent identical bids (same distance, same ETA), and ties are broken by truck
ID. So **all four neighbourhoods award T1 at the same moment**, and T1 cannot be in four
places at once.

Clear the Conversation filter and look at tick 1:

| Message | Meaning |
|---|---|
| N1 → T1 `accept-proposal / AWARD` (score 12.0) | N1 picks T1 |
| N2, N3, N4 → T1 `AWARD` | so does everyone else |
| T1 → N1 `agree / ACCEPT`, ETA 10 | T1 takes N1's job first |
| T1 → N2 `refuse / REJECT` **ETA_DEGRADED**: "bid ETA 9 but ETA is now 26" | T1 re-checks its plan and declines |
| T1 → N3, N4 `REJECT ETA_DEGRADED` (ETA 38, 33) | same |

**Do this:**
1. Open **Agent inspector** and select **T1**. Under *RECENT DECISIONS* you see *"accept
   N1-R001 … because re-check passed"* and *"reject award N2-R001 … because
   ETA_DEGRADED…"*. The agent computed these reasons itself; they are not scripted text.
2. Select **N1**. Its state is now `CONFIRMED N1-R001 -> T1`.

**What it means:**
- **A bid is not a commitment.** When a truck receives an award, it re-checks feasibility
  against what it has *already* accepted. This is how the system avoids double booking.
- N1's score is 12 while N2's is 8. N1 is a market with **HIGH** urgency, so waiting time
  weighs 1.5× more for it.

---

## Part 3: Minutes 2–4. The cascade (press **Step** three times)

Watch the system settle without any central controller:

- **Tick 2:** N2, N3 and N4 fall back to their next-best bid, **T2**. T2 accepts N2 and
  rejects N3 and N4 for the same reason. N1 sends `BID_REJECTED` (`reject-proposal`) to T2
  and T3: "you lost, T1 won".
- **Tick 3:** N3 and N4 try **T3**. T3 accepts N3 and rejects N4.
- **Tick 4:** the losers get their `BID_REJECTED` notices.

**On the map:** T1, T2 and T3 drive to N1, N2 and N3. Dashed lines show their remaining
routes. The communication graph shows the arrows; bold arrows are from the current minute.

**Puzzle:** N4 has run out of trucks to try. What will it do? Check **Agent inspector → N4**
before stepping on.

---

## Part 4: Minutes 5–8. N4 tries again (press **Step** four times)

- N4's inspector says *"retry tender later — … retry 1/3 at tick 6"*. Retries are bounded:
  after 3 failed rounds a request is marked UNSERVED.
- **Tick 6:** N4 sends a new call for proposals, **revision 2** of the same request (the
  *Rev/Ver* column shows `2/…`). Every truck is now busy, so they bid with **queue 1** and
  later ETAs: T1 33, T2 33, **T3 30**.
- **Tick 7:** N4 awards T3, which accepts N4 as its *second* job.

Filter **Conversation** = `N4-R001` to see this request's whole story across ticks 0–8.

---

## Part 5: Let it run and watch the physical work

1. Set **Delay per tick** to about 200–500 ms (the slider goes up to 2,000 ms) and press
   **Start**. Press **Pause** whenever you want a closer look. Pause takes effect
   immediately even at long delays.
2. What to watch:

| Tick | What you see |
|---|---|
| 9–12 | Trucks arrive and start **loading** (teal); the neighbourhood rings turn teal ("being served") |
| 22–25 | Loading finishes; the fill bars at N1–N3 drop to almost empty |
| 23 | T2 starts a **second negotiation**, this time with the facilities |
| 32–37 | T2 **unloads** at RF (purple); RF has only one bay |
| 39–45 | T1 unloads at RF after T2 has finished |

3. **Pause** around tick 30. In the feed, filter **Conversation** = `T2-S001`. This is the
   unloading-slot negotiation:
   - `cfp FACILITY_SLOT_REQUEST`: "I want to unload 565 kg recyclable from tick 32"
   - `propose FACILITY_SLOT_OFFER`: "bay 0, ticks 32–38, **offer expires 25**"
   - `accept-proposal FACILITY_SLOT_ACCEPT`
   - `confirm FACILITY_SLOT_CONFIRM`

   The offer has a deadline. If the truck accepted too late, the facility would refuse. An
   automated test covers exactly that case (`StaleAndExpiryTest`).

4. Check the **Metrics** tab and the **status bar** at the bottom. *Mass-balance error:
   0.0000 kg* means no waste was ever created or lost.

---

## Part 6: Break something yourself

1. Click **New run / Reset**, set the delay to 0, press **Start**, and **Pause** at about
   **tick 75**. If you overshoot, reset and use **Step**.
2. Open **Agent inspector → T2**. It should be loading at N1, with N2 queued as its next job.
3. **Predict first:** what happens to the waste already on T2? What happens to N1 and N2?
4. In the left panel choose Truck **T2**, Repair **30**, then click **Break down truck**.
   Press **Step** about 5 times.
5. Check your predictions:
   - **Map:** T2 turns red with an ✗ and stays where it is. Its load bars do not change, so
     the collected waste stays on the broken truck.
   - **Feed** (filter Type = `CANCEL`): T2 sends `failure / CANCEL` to N1 and N2.
   - **Event log:** `LOADING_INTERRUPTED` (collected and left-over kg recorded separately),
     N1 `REQUEST_PARTIAL` plus a new request for the remainder, N2 `REQUEST_REOPENED`, then
     new bids and awards to other trucks.
   - New calls for proposals also reach T2, which answers `DECLINE: BROKEN`.

Also try **Raise urgent request** (N3, +400 / +600 kg) and **Apply bay reduction** (WF,
1 bay). For each one, look first in the Event log, then follow the conversation in the feed.

---

## Part 7: Keep what you saw

- **Export JSON + CSV** saves the run to `runs\<runId>\`. `messages.csv` opens in Excel;
  filter the `status` column to `SENT` and you have the complete conversation log.
- **Open replay…** loads a saved `run.json`. The badge turns purple (**REPLAY**) and you can
  drag the slider through the recorded minutes. No agent decisions are re-executed.

---

## Check your understanding

1. Why did T1 *accept* N1 rather than N2, when both bids had ETA 9?
2. Why does each message appear as SENT, RECEIVED and PROCESSED, and when could you see SENT
   with no RECEIVED?
3. Why is N4's second call for proposals "revision 2" rather than a new request?

Try to answer before reading on.

---

## Answers

### 1. Why T1 accepted N1: processing order, not distance

Distance was not the deciding factor. All trucks start at the depot, which is almost equally
far from N1, N2 and N3:

| From depot to | Distance | Bid ETA |
|---|---|---|
| N1 | 5.0 km | 9 |
| N2 | 5.4 km | 9 |
| N3 | 5.2 km | 9 |

Distance shaped the *bids*, but it cannot explain the choice, because all four awards
reached T1 **in the same minute**.

The real reason is **processing order**. Each agent reads the messages waiting in its
mailbox in a fixed, sorted order: tick, then phase, then **sender ID**, then message ID. All
four awards have the same tick and phase, so `N1` sorts first, and T1 decides on N1's award
before it looks at the others:

1. **N1's award:** T1's plan is empty, the re-check passes, so it ACCEPTs (ETA 10).
2. **N2's award:** T1's plan is now: drive to N1, set up for 2 min, load about 1,330 kg at
   150 kg/min (about 9 min), then drive 3 km to N2. Arrival is around **tick 26** instead of
   the 9 it bid, more than 10 minutes worse, so it REJECTs with `ETA_DEGRADED`.
3. **N3 and N4** are rejected for the same reason.

So it is effectively "first come, first served", where "first" is decided by a
deterministic tie-break. That tie-break is what makes the run reproducible.

**A limitation worth noting in a report:** when choosing between awards, the truck does
**not** consider that N1 has HIGH urgency. N1 won only because its ID sorts first. A smarter
truck could collect all its awards first and accept the most valuable one.

### 2. SENT / RECEIVED / PROCESSED

Think of posting a letter:

| Record | Letter analogy | What actually happened in the code |
|---|---|---|
| **SENT** | You put it in the postbox | The sender called MaDKit (`sendWithRole` / `broadcastWithRole`), and MaDKit returned `SUCCESS`, i.e. placed the message in the receiver's mailbox |
| **RECEIVED** | The recipient opened it | During its turn, the receiver took it out of its mailbox |
| **PROCESSED** (or STALE / EXPIRED) | The recipient acted on it, or decided it was outdated | The receiver's actual decision |

**Why keep them separate?**
- The assignment requires recording send success/failure and receipt separately, and
  forbids fabricated logs. The three records prove that each step really happened.
- They show that a message can be **received but ignored**. For example, a late bid gets
  `RECEIVED` and then `EXPIRED`.
- They happen at **different times**. A truck replies in the trucks' phase of minute 1, but
  the neighbourhood only reads it in its own phase of minute 2, because neighbourhoods act
  *before* trucks in each minute.

**When do you see SENT without RECEIVED?**
- **At the very end of the run.** A truck that sends `COMPLETE` during the last minute
  (tick 119) puts it in the neighbourhood's mailbox. The neighbourhood would read it in
  minute 120, which is never simulated.
- **SEND_FAILED** (instead of SENT) appears when MaDKit refuses a send, e.g. when nobody
  currently plays the target role.

### 3. Revision 2 of the same request

It is still **the same need**: N4 still has its waste and still wants it collected. So it
keeps the same request ID, `N4-R001`. What changes is the **round** of asking: a
**revision** is a fresh call for proposals for the same request.

Two reasons for this design:

- **Fair waiting times.** The request's opening time stays at tick 0. When N4 is finally
  served, its waiting time counts from tick 0, not from tick 6. A brand-new request would
  hide 6 minutes of waiting.
- **Protection against mixed-up rounds.** Every bid and award carries the revision number
  (the **Rev/Ver** column in the feed). If a bid from round 1 arrived late, N4 would see
  `revision 1 ≠ current revision 2` and record it as **STALE** instead of using it. Without
  revisions, an old answer could be mistaken for a new one.

Revisions are also used after a breakdown: when a truck cancels, the neighbourhood
re-tenders the same request as a new revision.

### Verify the answers yourself

- **Q1:** Agent inspector → T1. The decisions at t1 appear in the order they were handled:
  N1 first, then the rejections.
- **Q2:** Message feed with "sends only" *unticked*. Click any BID; you will find it three
  times, with RECEIVED and PROCESSED one tick after SENT.
- **Q3:** Message feed, Conversation = `N4-R001`. The Rev/Ver column changes from `1/…` to
  `2/…` at tick 6.

---

Next: [Lesson 3 — The agents: who they are, what they know, how they decide](LESSON_03_AGENTS.md)
