# Metric definitions

All metrics are computed by the recorder from authoritative physical state (environment) and
from request lifecycle events reported by the neighbourhood agents. One tick = one minute.
Per-tick values are in `metrics.csv`; end-of-run values in `summary.csv` / `run.json`.

## Mass-balance ledger

For each waste type (recyclable, residual), at the end of every tick:

```
initial + generated + externally added  =  neighbourhood stock + truck loads + cumulative facility receipts
```

* *initial*: stock at tick 0 (scenario file).
* *generated*: external workload (`WorkloadPlan`) added in ENV_BEGIN.
* *externally added*: urgent-request injections (dashboard or scenario).
* *truck loads* include broken trucks.
* *overflow is not a separate term*: it is a subset of neighbourhood stock.

`massBalanceErrorKg` = |left − right| summed over the two types. A value above 0.001 kg raises a
`MASS_BALANCE_VIOLATION` event. In every run made during verification the error was 0.000000 kg.

## Collection and delivery

| Metric | Definition |
|---|---|
| Collected (by type) | cumulative kg moved from neighbourhood storage onto trucks (minute-by-minute loading) |
| Delivered to facility *F* | cumulative kg received by *F* at completed unloadings. **A receipt at the recycling facility is not evidence that recycling was completed.** |
| Uncollected | kg currently in neighbourhood storage |
| On trucks | kg currently loaded on trucks, including broken trucks |
| Overflow (kg) | Σ over neighbourhoods of max(0, stock − storage capacity) at the end of the tick |
| Overflowing neighbourhoods | count with overflow > 0 |
| Overflow exposure (kg·min) | cumulative sum of the per-tick overflow kg |
| Overflow neighbourhood-minutes | Σ over ticks of overflowing neighbourhoods |

## Requests and waiting

A **request** is opened by a neighbourhood when its stock reaches its threshold (or on an urgent
call). In the fixed-plan baseline no message is sent, but the same threshold event opens a
*service need* so that waiting times are comparable.

| Metric | Definition |
|---|---|
| Waiting time | service start tick (first loading tick at the site for that request) − opening tick |
| Served requests | requests whose service started |
| Mean / median / max wait | over **served requests only** |
| Outstanding requests | open requests whose service has not started, at the end of the tick |
| Oldest outstanding age | now − opening tick of the oldest outstanding request |
| Unserved | requests closed as UNSERVED (no feasible bid after the bounded retries, or service window closed) |
| Partial collections | requests closed as PARTIAL: truck full, collection interrupted (breakdown), or remainder ≥ threshold |
| Outstanding at end | requests still open (not served, not closed) when the run ends — reported separately, **not** counted as served and not included in wait statistics (right-censored) |

A request re-tendered after a cancellation keeps its original opening tick; a remainder after a
partial collection becomes a new request with its own opening tick.

## Trucks and facilities

| Metric | Definition |
|---|---|
| Travel distance | km driven (odometer), per truck and total |
| Utilisation | minutes spent moving, loading (incl. set-up) or unloading ÷ minutes elapsed since the truck became available. Queueing and broken minutes count as not busy. |
| Facility queue length | trucks waiting at the facility gate (not yet in a bay) |
| Peak queue | maximum queue length over the run |
| Queued truck-minutes | Σ over ticks of the queue length |
| Messages | SENT, SEND_FAILED (MaDKit return code ≠ SUCCESS), STALE, EXPIRED counts |
| Truck × neighbourhood | number of loading sessions (and kg) per truck per neighbourhood, including interrupted ones |

## End-of-run caveats

* Waste on trucks at the end has been collected but not delivered; it is reported as *on trucks*.
* Messages sent during the final tick are delivered to MaDKit mailboxes but cannot be read,
  because the next tick is not simulated; they appear as SENT without a RECEIVED record.
