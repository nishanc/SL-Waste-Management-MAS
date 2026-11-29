# Lesson 1 — The domain: what we are modelling

## The real-world problem

Picture a town council in Sri Lanka that has to collect household and market waste every
morning. It faces the same problem every day:

- **Waste keeps appearing.** Homes and markets produce it continuously, not just when the
  truck comes.
- **Storage is limited.** Each neighbourhood has collection points (bins, a skip) that fill
  up. When they are full, waste spills onto the street.
- **Trucks are limited.** The council has only a few trucks. Each can carry only so much,
  and they spend real time driving, loading and unloading.
- **Waste must go somewhere.** Recyclables go to a recycling centre and everything else to a
  disposal site. Those places have their own limits: only a few unloading bays, and only so
  much they can accept in a day.
- **Things go wrong.** A truck breaks down, a market suddenly produces a mountain of rubbish,
  or a facility closes a bay for maintenance.

The question the council cares about:

> **Who collects what, when, and in what order, so that waste doesn't overflow and nobody
> waits too long, using the trucks and facilities they actually have?**

## Our fictional council

The project models a made-up council, the **Kelani Riverside Urban Council**. Every name,
road and number in it is synthetic.

| Thing | In the default scenario |
|---|---|
| **Neighbourhoods** (where waste is produced) | N1 Araliya Market, N2 Kumbuk Gardens, N3 Nelum Terrace, N4 Mal Watta Housing |
| **Trucks** | T1, T2, T3, all starting at the Council Truck Depot |
| **Recycling facility** | RF, Green Loop Recycling Centre: recyclables only, 1 unloading bay |
| **Residual-waste facility** | WF, Residual Transfer Station: everything else, 2 bays |
| **Road network** | 12 points (depot, 4 neighbourhoods, 2 facilities, 5 junctions) joined by 17 roads of 1.5–4.4 km |

All of this is visible on the dashboard map. The scenario file is
`src/main/resources/scenarios/default-council.json`.

## Units and properties

The model uses plain physical units, so results are easy to interpret:

- **Time:** one simulation step (a "tick") is **one minute**. A run lasts **120 minutes**,
  roughly a morning collection shift.
- **Waste:** in **kilograms**, of two types: **recyclable** and **residual** (everything
  else).
- **Distance:** in **kilometres**. Trucks drive at 0.6 km/min (about 36 km/h).

**A neighbourhood** has:
- how much waste it currently holds, by type
- a storage capacity (2,200–2,600 kg); anything above it counts as **overflow**
- a generation rate, e.g. the market produces about 11 kg of recyclables and 16 kg of
  residual waste per minute, with busier "peak" periods
- a threshold: when storage is 40% full, it asks for collection
- a service window (when collection is acceptable) and an urgency level (the market is HIGH)

**A truck** has:
- two separate compartments: 1,800 kg recyclable, 2,800 kg residual
- a loading speed of 150 kg per minute, plus 2 minutes of setup at each stop
- a position on the road network and a status: idle, moving, loading, queued, unloading or
  broken

**A facility** has:
- the waste types it accepts
- a total receiving capacity for the shift (6,500 kg at RF, 11,000 kg at WF)
- a number of unloading bays; each unloading takes 6 minutes

## The tensions that make it interesting

With unlimited trucks the problem would be trivial. These tensions are what make it worth
modelling:

1. **Competition for trucks:** several neighbourhoods want collection at the same time, so
   someone has to wait.
2. **Competition for bays:** RF has only one bay, so two trucks arriving together means one
   queues.
3. **Truck capacity:** a truck full of residual waste cannot take more until it unloads,
   which means a detour to the facility.
4. **Travel time:** a truck at the far end of town cannot help a neighbourhood across the
   map quickly.
5. **Surprises:** breakdowns, urgent requests and bay closures force plans to change
   mid-shift.

## What we deliberately leave out

Every model simplifies. This one has:

- no traffic: trucks always drive at the same speed
- no crews, fuel, costs or shift breaks
- one loading point per neighbourhood: only one truck loads there at a time
- waste generation from a seeded random pattern, not real data
- "delivery" to a facility means only that the facility received the waste. The model does
  not follow what happens to it afterwards, so it is **not proof of recycling**.

## Why a *multi-agent* model

A traditional approach would put one central computer in charge of planning every truck's
route. This assignment takes a different view: **each party is an independent
decision-maker with its own goals and only partial knowledge.**

| Party | Wants | Knows |
|---|---|---|
| **Neighbourhood** | timely service, no overflow | its own bins, not where the trucks are |
| **Truck** | sensible, feasible work | its own position, load and plans, not other trucks' plans |
| **Facility** | an unloading schedule it can actually handle | its own bays and capacity |

They coordinate by **talking to each other** (requests, offers, agreements) instead of being
told what to do. Each party becomes an **agent** in the model, and the "talking" is the
negotiation protocol (see `docs/PROTOCOL.md`).

## What the model lets us ask

- Does negotiation between agents collect more waste than trucks following fixed routes?
  (In our runs, yes: about 22% more. See `docs/EXPERIMENTS.md`.)
- When a truck breaks down, do the others pick up its work without a central controller?
- How does an urgent request reshuffle everyone else's plans?
- If one tiny thing changes, such as one truck starting a minute late, how differently does
  the whole morning unfold?

---

Next: [Lesson 2 — Your first simulation, minute by minute](LESSON_02_FIRST_SIMULATION.md)
