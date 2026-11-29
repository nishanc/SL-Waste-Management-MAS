package lk.cleanlanka.mas.sim;

/**
 * Explicit phases executed, in this order, inside every simulation tick by
 * {@link WasteScheduler}. Within a phase, agents are activated in ascending application-id
 * order.
 * <p>
 * <b>Message eligibility rule.</b> A message stamped (tick t, phase p) may be processed by
 * an agent acting in (tick t', phase p') only if t &lt; t', or t == t' and p &lt; p'.
 * Messages that are not yet eligible stay deferred in the agent's local buffer. Because
 * every activation is sequential on the scheduler thread, same-tick ordering is therefore
 * fully determined by the phase order and the agent-id order.
 */
public enum Phase {
	/** Environment: availability, repairs, scheduled + user disruptions, waste generation. */
	ENV_BEGIN,
	/** Neighbourhood agents: observe, handle messages, tender/award collections. */
	NEIGHBOURHOODS,
	/** Truck agents: observe, handle messages, bid/accept, choose physical actions. */
	TRUCKS,
	/** Facility agents: observe, handle messages, offer/confirm unloading slots. */
	FACILITIES,
	/** Environment: execute and validate physical actions (travel, loading, unloading). */
	PHYSICS,
	/** Monitoring agents: consume status broadcasts. */
	MONITORING,
	/** Environment: mass balance, metrics, snapshot recording. */
	RECORD,
	/** MaDKit viewer: publish an immutable frame to the dashboard. */
	VIEW
}
