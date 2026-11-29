package lk.cleanlanka.mas.sim;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import lk.cleanlanka.mas.acl.AclMessage;
import lk.cleanlanka.mas.acl.MessageType;
import lk.cleanlanka.mas.agents.CleanLankaAgent;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.MetricSample;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.AgentView;
import lk.cleanlanka.mas.record.Snapshots.NeighbourhoodSnap;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;
import madkit.kernel.Agent.ReturnCode;

/**
 * Monitoring agent (group {@code monitoring}, role {@code observer}) and run recorder.
 * <p>
 * As an agent it consumes the STATUS_UPDATE broadcasts that trucks and facilities send to
 * the observer role. As a recorder it is instrumentation: agents and the environment
 * report what they actually did (send calls with MaDKit return codes, mailbox receipts,
 * handling outcomes, physical events). It never decides anything and is never used as a
 * substitute for inter-agent messages. All record methods are synchronized so that the
 * session controller can copy the record safely from another thread.
 */
public final class EventRecorder extends CleanLankaAgent {

	public static final String ID = "RECORDER";

	private final List<SimEvent> events = new ArrayList<>();
	private final List<MessageRecord> messages = new ArrayList<>();
	private final List<MetricSample> metrics = new ArrayList<>();
	private final List<WorldSnapshot> snapshots = new ArrayList<>();
	private final Map<String, RequestTrack> requests = new LinkedHashMap<>();
	private final Set<String> overflowing = new HashSet<>();
	private final List<String> statusLog = new ArrayList<>();
	private long seq;
	private long sent;
	private double cumulativeOverflow;
	private volatile WorldSnapshot latest;

	/** Lifecycle of one collection request (or, in fixed-plan mode, one service need). */
	static final class RequestTrack {
		final String requestId;
		final String neighbourhood;
		final int opened;
		int serviceStart = -1;
		int closed = -1;
		String status = "OPEN";
		String truck;
		boolean urgent;

		RequestTrack(String requestId, String neighbourhood, int opened, boolean urgent) {
			this.requestId = requestId;
			this.neighbourhood = neighbourhood;
			this.opened = opened;
			this.urgent = urgent;
		}
	}

	public EventRecorder(RunContext ctx) {
		super(ID, ctx);
		ctx.attachRecorder(this);
	}

	@Override
	protected Phase myPhase() {
		return Phase.MONITORING;
	}

	@Override
	protected void setupRoles() {
		joinRole(CleanLankaOrganization.MONITORING, CleanLankaOrganization.OBSERVER);
	}

	/** Activated in {@link Phase#MONITORING}: logs status broadcasts received as observer. */
	public void observePhase() {
		for (AclMessage m : takeEligibleMessages()) {
			if (m.type() == MessageType.STATUS_UPDATE) {
				synchronized (this) {
					statusLog.add("t" + m.tick() + " " + m.senderId() + ": " + m.content().summary());
					if (statusLog.size() > 200) {
						statusLog.remove(0);
					}
				}
				handled(m, Status.PROCESSED, "logged by observer");
			} else {
				handled(m, Status.PROCESSED, "observer ignores " + m.type());
			}
		}
	}

	// ------------------------------------------------------------------ events

	public synchronized SimEvent event(EventType type, List<String> entities, Map<String, Object> details,
			String text) {
		SimEvent e = new SimEvent(ctx.runId(), ++seq, ctx.tick(), ctx.clock().phase().name(), type, entities,
				details == null ? null : new TreeMap<>(details), text);
		events.add(e);
		return e;
	}

	// ------------------------------------------------------------------ messages

	public synchronized void messageSent(AclMessage m, String agentId, ReturnCode rc) {
		boolean ok = rc == ReturnCode.SUCCESS;
		if (ok) {
			sent++;
		}
		messages.add(record(m, ok ? Status.SENT : Status.SEND_FAILED, agentId, rc.name(),
				ok ? null : "MaDKit refused the send: " + rc, m.toFipaString()));
	}

	public synchronized void messageReceived(AclMessage m, String receiverId) {
		messages.add(record(m, Status.RECEIVED, receiverId, null, null, null));
	}

	public synchronized void messageHandled(AclMessage m, String receiverId, Status status, String note) {
		messages.add(record(m, status, receiverId, null, note, null));
	}

	private MessageRecord record(AclMessage m, Status status, String agent, String code, String note, String fipa) {
		return new MessageRecord(ctx.runId(), ++seq, ctx.tick(), ctx.clock().phase().name(), status, agent,
				m.messageId(), m.type().name(), m.performative().fipaName(), m.protocol(), m.senderId(),
				m.receiverIds(), m.conversationId(), m.inReplyTo(), m.requestId(), m.revision(),
				m.assignmentVersion(), m.replyByTick(), m.tick(), m.content().summary(), m.contentText(), code, note,
				fipa);
	}

	// ------------------------------------------------------------------ requests

	public synchronized void requestOpened(String requestId, String neighbourhood, boolean urgent) {
		requests.putIfAbsent(requestId, new RequestTrack(requestId, neighbourhood, ctx.tick(), urgent));
	}

	public synchronized void requestServiceStarted(String requestId, String truckId) {
		RequestTrack r = requests.get(requestId);
		if (r != null && r.serviceStart < 0) {
			r.serviceStart = ctx.tick();
			r.truck = truckId;
		}
	}

	public synchronized void requestClosed(String requestId, String status) {
		RequestTrack r = requests.get(requestId);
		if (r != null && r.closed < 0) {
			r.closed = ctx.tick();
			r.status = status;
		}
	}

	public synchronized void requestUrgent(String requestId) {
		RequestTrack r = requests.get(requestId);
		if (r != null) {
			r.urgent = true;
		}
	}

	// ------------------------------------------------------------------ end of tick

	/** Builds metrics and the world snapshot for the tick (called in {@link Phase#RECORD}). */
	public void endOfTick(PhysicalState ps, double massError, boolean finished) {
		// Agent views are read on the scheduler thread, at the record phase, when no agent runs.
		List<AgentView> views = new ArrayList<>();
		for (CleanLankaAgent a : ctx.directory().agents()) {
			views.add(a.view());
		}
		synchronized (this) {
			int now = ps.tick();
			double overflow = 0;
			int overflowCount = 0;
			List<NeighbourhoodSnap> sites = new ArrayList<>();
			for (NeighbourhoodSnap n : ps.neighbourhoods()) {
				overflow += n.overflowKg();
				boolean over = n.overflowKg() > 1e-6;
				if (over) {
					overflowCount++;
					if (overflowing.add(n.id())) {
						event(EventType.OVERFLOW_STARTED, List.of(n.id()), Map.of("overflowKg", n.overflowKg()),
								n.id() + " storage overflowing");
					}
				} else if (overflowing.remove(n.id())) {
					event(EventType.OVERFLOW_ENDED, List.of(n.id()), null, n.id() + " no longer overflowing");
				}
				AgentView v = views.stream().filter(x -> x.id().equals(n.id())).findFirst().orElse(null);
				sites.add(new NeighbourhoodSnap(n.id(), n.name(), n.node(), n.x(), n.y(), n.recyclableKg(),
						n.residualKg(), n.capacityKg(), n.overflowKg(), n.urgency(), n.loadingTruck(),
						v == null ? "" : v.state()));
			}
			cumulativeOverflow += overflow;

			int outstanding = 0;
			int oldest = 0;
			int served = 0;
			long waitSum = 0;
			int maxWait = 0;
			int unserved = 0;
			int partial = 0;
			for (RequestTrack r : requests.values()) {
				if (r.serviceStart >= 0) {
					served++;
					int w = r.serviceStart - r.opened;
					waitSum += w;
					maxWait = Math.max(maxWait, w);
				} else if (r.closed < 0) {
					outstanding++;
					oldest = Math.max(oldest, now - r.opened);
				}
				if ("UNSERVED".equals(r.status)) {
					unserved++;
				}
				if ("PARTIAL".equals(r.status)) {
					partial++;
				}
			}
			Map<String, Integer> queue = new TreeMap<>();
			Map<String, Integer> unloading = new TreeMap<>();
			ps.facilities().forEach(f -> {
				queue.put(f.id(), f.queue().size());
				unloading.put(f.id(), f.unloading().size());
			});
			double totalKm = ps.travelKm().values().stream().mapToDouble(Double::doubleValue).sum();
			MetricSample ms = new MetricSample(now, ps.collectedCumulative().recyclable(),
					ps.collectedCumulative().residual(), new TreeMap<>(ps.deliveredByFacility()),
					ps.ledger().inNeighbourhoods()[0], ps.ledger().inNeighbourhoods()[1],
					ps.ledger().onTrucks()[0] + ps.ledger().onTrucks()[1], overflow, overflowCount,
					cumulativeOverflow, outstanding, oldest, served, served == 0 ? 0 : (double) waitSum / served,
					maxWait, unserved, partial, new TreeMap<>(ps.travelKm()), totalKm, new TreeMap<>(ps.utilisation()),
					queue, unloading, sent, ps.brokenTrucks(), massError);
			metrics.add(ms);
			WorldSnapshot snap = new WorldSnapshot(now, finished, ps.trucks(), sites, ps.facilities(), views, ms,
					ps.ledger());
			snapshots.add(snap);
			latest = snap;
		}
	}

	@Override
	public AgentView view() {
		synchronized (this) {
			int n = statusLog.size();
			return new AgentView(id, "Monitoring observer", roles(), "recording",
					Map.of("events", Long.toString(events.size()), "message records", Long.toString(messages.size()),
							"status broadcasts logged", Integer.toString(n)),
					"-", List.of(), recentDecisions(10), statusLog.subList(Math.max(0, n - 15), n));
		}
	}

	// ------------------------------------------------------------------ read access (copies)

	public WorldSnapshot latest() {
		return latest;
	}

	public synchronized List<SimEvent> events() {
		return List.copyOf(events);
	}

	public synchronized List<MessageRecord> messages() {
		return List.copyOf(messages);
	}

	public synchronized List<MetricSample> metrics() {
		return List.copyOf(metrics);
	}

	public synchronized List<WorldSnapshot> snapshots() {
		return List.copyOf(snapshots);
	}

	public synchronized List<MessageRecord> messagesFrom(int index) {
		return index >= messages.size() ? List.of() : List.copyOf(messages.subList(index, messages.size()));
	}

	public synchronized List<SimEvent> eventsFrom(int index) {
		return index >= events.size() ? List.of() : List.copyOf(events.subList(index, events.size()));
	}

	/** Request lifecycle table (requestId, neighbourhood, opened, serviceStart, closed, status, truck, urgent). */
	public synchronized List<Map<String, Object>> requestTable() {
		List<Map<String, Object>> l = new ArrayList<>();
		for (RequestTrack r : requests.values()) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("requestId", r.requestId);
			m.put("neighbourhood", r.neighbourhood);
			m.put("openedTick", r.opened);
			m.put("serviceStartTick", r.serviceStart);
			m.put("closedTick", r.closed);
			m.put("status", r.closed < 0 && r.serviceStart < 0 ? "OUTSTANDING_AT_END" : r.status);
			m.put("truck", r.truck);
			m.put("urgent", r.urgent);
			l.add(m);
		}
		return l;
	}
}
