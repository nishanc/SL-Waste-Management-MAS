package lk.cleanlanka.mas.agents;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import lk.cleanlanka.mas.acl.AclMessage;
import lk.cleanlanka.mas.acl.Content;
import lk.cleanlanka.mas.acl.MessageType;
import lk.cleanlanka.mas.acl.Performative;
import lk.cleanlanka.mas.config.ScenarioConfig.FacilityConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.Mode;
import lk.cleanlanka.mas.config.ScenarioConfig.ProtocolConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.TruckConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.Urgency;
import lk.cleanlanka.mas.model.Load;
import lk.cleanlanka.mas.model.WasteType;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.Snapshots.AgentView;
import lk.cleanlanka.mas.sim.Perception.TruckPerception;
import lk.cleanlanka.mas.sim.Perception.TruckStatus;
import lk.cleanlanka.mas.sim.Phase;
import lk.cleanlanka.mas.sim.PhysicalEvent;
import lk.cleanlanka.mas.sim.RunContext;
import lk.cleanlanka.mas.sim.TruckAction;
import lk.cleanlanka.mas.sim.WasteEnvironment;
import madkit.kernel.AgentAddress;

import static lk.cleanlanka.mas.sim.CleanLankaOrganization.COLLECTION;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.COLLECTOR;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.DISPOSAL_OPERATOR;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.MONITORING;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.OBSERVER;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.PROCESSING;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.RECYCLER;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.REPORTER;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.TRANSPORTER;

/**
 * A collection truck. Roles: {@code collection/collector}, {@code processing/transporter},
 * {@code monitoring/reporter}.
 * <p>
 * <b>Objective:</b> feasible collections with reasonable travel and workload.
 * <b>Local knowledge:</b> own position, load, status and commitments (perceived), the shared
 * map and public facility locations/unloading times, and messages received. A truck
 * estimates arrival times by simulating its own plan; it never sees other trucks' plans.
 */
public final class TruckAgent extends CleanLankaAgent {

	/** An award is refused if the re-checked ETA is more than this many minutes later than the bid ETA. */
	public static final int ETA_DEGRADATION_TOLERANCE = 10;

	private final TruckConfig cfg;
	private final boolean coordinated;
	private final ProtocolConfig proto;
	private TruckPerception p;
	private final List<Commitment> commitments = new ArrayList<>();
	private final Map<String, BidRecord> bids = new TreeMap<>();
	private final Map<WasteType, SlotNegotiation> negotiations = new EnumMap<>(WasteType.class);
	private final Map<String, Reservation> reservations = new TreeMap<>();
	private final Map<String, Load> interruptedCollected = new HashMap<>();
	private final Map<String, Integer> jobsByNeighbourhood = new TreeMap<>();
	private int slotSeq;
	private int routeIndex;
	private Load loadAtLoadingStart = Load.ZERO;
	private Load delivered = Load.ZERO;
	private String lastTarget;

	/** A confirmed collection commitment (private plan entry). */
	static final class Commitment {
		final String requestId;
		final String neighbourhoodId;
		final String node;
		final AgentAddress neighbourhood;
		final int revision;
		int version;
		final double expR;
		final double expS;
		final int windowEnd;
		boolean urgent;
		int eta;
		boolean active;
		boolean notified;

		Commitment(String requestId, String neighbourhoodId, String node, AgentAddress neighbourhood, int revision,
				int version, double expR, double expS, int windowEnd, boolean urgent, int eta) {
			this.requestId = requestId;
			this.neighbourhoodId = neighbourhoodId;
			this.node = node;
			this.neighbourhood = neighbourhood;
			this.revision = revision;
			this.version = version;
			this.expR = expR;
			this.expS = expS;
			this.windowEnd = windowEnd;
			this.urgent = urgent;
			this.eta = eta;
		}

		double exp(WasteType t) {
			return t == WasteType.RECYCLABLE ? expR : expS;
		}
	}

	/** An outstanding bid; NOT a commitment. */
	record BidRecord(String requestId, int revision, String neighbourhoodId, String node, AgentAddress neighbourhood,
			int eta, double expR, double expS, int validUntil, boolean urgent, int windowEnd) {
	}

	enum SlotState {
		COLLECTING, AWAITING_CONFIRM, RETRY
	}

	static final class SlotNegotiation {
		final String conversation;
		final WasteType type;
		final double qty;
		final int deadline;
		SlotState state = SlotState.COLLECTING;
		final List<AclMessage> offers = new ArrayList<>();
		AclMessage chosen;
		int confirmBy;
		int retryAt;

		SlotNegotiation(String conversation, WasteType type, double qty, int deadline) {
			this.conversation = conversation;
			this.type = type;
			this.qty = qty;
			this.deadline = deadline;
		}
	}

	record Reservation(String id, String facilityId, String node, WasteType type, double qty, int start, int end,
			AgentAddress facility, String conversation) {
	}

	public TruckAgent(TruckConfig cfg, RunContext ctx) {
		super(cfg.id(), ctx);
		this.cfg = cfg;
		this.coordinated = ctx.config().mode() == Mode.COORDINATED;
		this.proto = ctx.protocol();
	}

	@Override
	protected Phase myPhase() {
		return Phase.TRUCKS;
	}

	@Override
	protected void setupRoles() {
		joinRole(COLLECTION, COLLECTOR);
		joinRole(PROCESSING, TRANSPORTER);
		joinRole(MONITORING, REPORTER);
	}

	private WasteEnvironment env() {
		return getEnvironment();
	}

	private boolean operational() {
		return p != null && p.status() != TruckStatus.BROKEN && p.status() != TruckStatus.UNAVAILABLE;
	}

	private boolean busyPhysically() {
		return p.status() == TruckStatus.LOADING || p.status() == TruckStatus.QUEUED
				|| p.status() == TruckStatus.UNLOADING;
	}

	// ====================================================================== behaviour

	/** Activated once per tick in {@link Phase#TRUCKS}. */
	public void truckPhase() {
		p = env().perceive(this);
		for (PhysicalEvent e : p.events()) {
			onPhysical(e);
		}
		for (AclMessage m : takeEligibleMessages()) {
			handle(m);
		}
		manageSlotNegotiations();
		decideAction();
	}

	// ---------------------------------------------------------------------- physical events

	private void onPhysical(PhysicalEvent e) {
		switch (e) {
		case PhysicalEvent.BrokeDown b -> onBreakdown(b);
		case PhysicalEvent.Repaired r -> {
			decide("resume work", "repaired; continuing with " + p.load() + " on board");
			statusToObservers("REPAIRED", "resuming with " + p.load());
		}
		case PhysicalEvent.BecameAvailable a -> decide("start shift", "available at " + p.node());
		case PhysicalEvent.LoadingStarted ls -> {
			Commitment c = find(ls.requestId());
			if (c != null) {
				c.active = true;
			}
			loadAtLoadingStart = p.load();
		}
		case PhysicalEvent.LoadingFinished lf -> onLoadingFinished(lf);
		case PhysicalEvent.UnloadingFinished uf -> {
			reservations.remove(uf.reservationId());
			delivered = delivered.plus(Load.of(uf.type(), uf.quantityKg()));
			decide("unloaded at " + uf.facilityId(), String.format(Locale.ROOT, "delivered %.0f kg %s",
					uf.quantityKg(), uf.type()));
		}
		case PhysicalEvent.UnloadingAborted ua -> reservations.remove(ua.reservationId());
		case PhysicalEvent.QueueLeft ql -> {
			if (!"BREAKDOWN".equals(ql.reason())) {
				Reservation r = reservations.remove(ql.reservationId());
				decide("left queue at " + ql.facilityId(), "environment removed the truck: " + ql.reason());
				if (r != null && !"RESERVATION_INVALID".equals(ql.reason())) {
					cancelReservation(r, "QUEUE_REJECTED_" + ql.reason());
				}
			}
		}
		case PhysicalEvent.ActionRejected ar -> onActionRejected(ar);
		default -> {
		}
		}
	}

	private void onLoadingFinished(PhysicalEvent.LoadingFinished lf) {
		if (lf.interrupted()) {
			interruptedCollected.put(lf.requestId(), lf.collected());
			return;
		}
		jobsByNeighbourhood.merge(lf.neighbourhoodId(), 1, Integer::sum);
		if (!coordinated) {
			routeIndex++;
			decide("fixed route: next stop", "finished " + lf.neighbourhoodId() + " (" + lf.reason() + ")");
			return;
		}
		Commitment c = find(lf.requestId());
		if (c == null) {
			return;
		}
		commitments.remove(c);
		boolean partial = "TRUCK_FULL".equals(lf.reason());
		sendTo(message(MessageType.COMPLETE, COLLECTION, COLLECTOR).conversationId(c.requestId)
				.request(c.requestId, c.revision, c.version)
				.content(new Content.Complete(lf.collected().recyclable(), lf.collected().residual(),
						lf.leftAtSite().recyclable(), lf.leftAtSite().residual(), lf.startTick(), lf.tick(), partial,
						lf.reason())),
				c.neighbourhood, COLLECTOR);
		decide("report completion of " + c.requestId, "collected " + lf.collected() + " (" + lf.reason() + ")");
	}

	private void onActionRejected(PhysicalEvent.ActionRejected ar) {
		if (ar.action().startsWith("StartLoading") && ar.reason().equals("NO_VALID_PASS") && !commitments.isEmpty()) {
			Commitment c = commitments.remove(0);
			decide("drop commitment " + c.requestId, "the neighbourhood's loading pass is no longer valid "
					+ "(cancelled or superseded)");
		} else if (ar.action().startsWith("JoinQueue")) {
			for (Reservation r : List.copyOf(reservations.values())) {
				if (ar.action().contains(r.id())) {
					reservations.remove(r.id());
					cancelReservation(r, "JOIN_REJECTED_" + ar.reason());
					decide("drop reservation " + r.id(), "queue join rejected: " + ar.reason());
				}
			}
		} else {
			decide("wait", "action rejected: " + ar.reason());
		}
	}

	private void onBreakdown(PhysicalEvent.BrokeDown b) {
		for (Commitment c : commitments) {
			Load col = c.active ? interruptedCollected.getOrDefault(c.requestId, Load.ZERO) : Load.ZERO;
			sendTo(message(MessageType.CANCEL, Performative.FAILURE, COLLECTION, COLLECTOR).conversationId(c.requestId)
					.request(c.requestId, c.revision, c.version)
					.content(new Content.Cancel("TRUCK_BREAKDOWN", col.recyclable(), col.residual(),
							"repair expected at tick " + b.repairAtTick())),
					c.neighbourhood, COLLECTOR);
		}
		int n = commitments.size();
		commitments.clear();
		bids.clear();
		for (Reservation r : List.copyOf(reservations.values())) {
			cancelReservation(r, "TRUCK_BREAKDOWN");
		}
		reservations.clear();
		for (SlotNegotiation neg : negotiations.values()) {
			if (neg.state == SlotState.AWAITING_CONFIRM && neg.chosen != null) {
				Content.SlotOffer o = neg.chosen.contentAs(Content.SlotOffer.class);
				sendTo(slotMsg(MessageType.FACILITY_SLOT_CANCEL, Performative.CANCEL, neg.conversation)
						.content(new Content.SlotCancel(o.reservationId(), "TRUCK_BREAKDOWN", null)),
						neg.chosen.getSender(), TRANSPORTER);
			}
		}
		negotiations.clear();
		decide("report breakdown and cancel " + n + " commitment(s)",
				"broke down while " + b.during() + "; " + p.load() + " stays on board; repair at tick "
						+ b.repairAtTick());
		statusToObservers("BROKEN", "repair at tick " + b.repairAtTick() + ", load on board " + p.load());
	}

	private void statusToObservers(String state, String detail) {
		broadcastToRole(message(MessageType.STATUS_UPDATE, MONITORING, REPORTER).conversationId(id + "-status")
				.request(id + "-status", 0, 0).content(new Content.Status(state, -1, p.node(), detail)), MONITORING,
				OBSERVER, REPORTER);
	}

	// ---------------------------------------------------------------------- messages

	private void handle(AclMessage m) {
		switch (m.type()) {
		case COLLECTION_REQUEST -> onCallForProposals(m);
		case AWARD -> onAward(m);
		case BID_REJECTED -> {
			BidRecord br = bids.get(m.requestId());
			if (br != null && br.revision() == m.revision()) {
				bids.remove(m.requestId());
				handled(m, Status.PROCESSED, "bid released");
			} else {
				handled(m, Status.STALE, "no matching outstanding bid");
			}
		}
		case CANCEL -> onCancelFromNeighbourhood(m);
		case FACILITY_SLOT_OFFER -> onSlotOffer(m);
		case FACILITY_SLOT_CONFIRM -> onSlotConfirm(m);
		case FACILITY_SLOT_CANCEL -> onSlotCancel(m);
		case DECLINE -> {
			SlotNegotiation neg = negotiationFor(m.conversationId());
			handled(m, neg == null ? Status.STALE : Status.PROCESSED, "facility declined: " + m.content().summary());
		}
		case NOT_UNDERSTOOD -> handled(m, Status.PROCESSED, "peer did not understand: " + m.content().summary());
		default -> notUnderstood(m, m.protocol().equals(AclMessage.PROTOCOL_FACILITY) ? PROCESSING : COLLECTION,
				m.protocol().equals(AclMessage.PROTOCOL_FACILITY) ? TRANSPORTER : COLLECTOR,
				"a truck does not handle " + m.type());
		}
	}

	private void decline(AclMessage m, String reason, String detail) {
		replyTo(m, message(MessageType.DECLINE, COLLECTION, COLLECTOR)
				.request(m.requestId(), m.revision(), m.assignmentVersion()).content(new Content.Decline(reason, detail)),
				COLLECTOR);
		handled(m, Status.PROCESSED, "declined: " + reason);
	}

	private void onCallForProposals(AclMessage m) {
		Content.CollectionRequest c = m.contentAs(Content.CollectionRequest.class);
		if (tick() > m.replyByTick()) {
			handled(m, Status.EXPIRED, "call for proposals already closed");
			return;
		}
		if (!coordinated) {
			decline(m, "FIXED_PLAN", "truck follows its fixed route");
			return;
		}
		if (!operational()) {
			decline(m, p.status().name(), p.status() == TruckStatus.BROKEN ? "repair at tick " + p.brokenUntil()
					: "not yet available");
			return;
		}
		Commitment existing = find(m.requestId());
		if (existing == null && commitments.size() >= cfg.maxCommitments()) {
			decline(m, "BUSY", commitments.size() + " commitments (max " + cfg.maxCommitments() + ")");
			return;
		}
		boolean urgent = c.urgency() == Urgency.URGENT;
		Arrival a = estimate(m.requestId(), c.node(), c.recyclableKg(), c.residualKg(), urgent);
		double requested = c.recyclableKg() + c.residualKg();
		double collectable = a.collectR() + a.collectS();
		if (a.tick() > c.windowEnd()) {
			decline(m, "LATE", "earliest arrival " + a.tick() + " > window end " + c.windowEnd());
			return;
		}
		if (collectable + 1e-6 < Math.min(proto.minUsefulCollectKg(), requested)) {
			decline(m, "NO_CAPACITY", "could take only " + kg(collectable));
			return;
		}
		int validUntil = c.bidDeadline() + proto.acceptWindowTicks() + 1;
		replyTo(m, message(MessageType.BID, COLLECTION, COLLECTOR).replyWith(id + "/" + m.requestId() + "/r"
				+ m.revision()).replyBy(validUntil).request(m.requestId(), m.revision(), m.assignmentVersion())
				.content(new Content.Bid(id, a.tick(), a.collectR(), a.collectS(), commitments.size(), a.extraKm(),
						validUntil)),
				COLLECTOR);
		bids.put(m.requestId(), new BidRecord(m.requestId(), m.revision(), c.neighbourhoodId(), c.node(),
				m.getSender(), a.tick(), c.recyclableKg(), c.residualKg(), validUntil, urgent, c.windowEnd()));
		handled(m, Status.PROCESSED, "bid sent");
		decide("bid for " + m.requestId(), String.format(Locale.ROOT,
				"ETA %d <= window %d, can take %.0f of %.0f kg, %d queued job(s), +%.1f km%s", a.tick(),
				c.windowEnd(), collectable, requested, commitments.size(), a.extraKm(),
				existing != null ? " (re-plan of my own assignment)" : ""));
	}

	private void reject(AclMessage m, String reason, String detail) {
		replyTo(m, message(MessageType.REJECT, COLLECTION, COLLECTOR)
				.request(m.requestId(), m.revision(), m.assignmentVersion()).content(new Content.Reject(reason, detail)),
				COLLECTOR);
		handled(m, Status.PROCESSED, "award rejected: " + reason);
		decide("reject award " + m.requestId(), reason + (detail == null ? "" : " - " + detail));
	}

	private void onAward(AclMessage m) {
		BidRecord br = bids.remove(m.requestId());
		if (br == null || br.revision() != m.revision()) {
			reject(m, "NO_MATCHING_BID", "no outstanding bid for revision " + m.revision());
			return;
		}
		if (tick() > br.validUntil()) {
			reject(m, "BID_EXPIRED", "bid valid until " + br.validUntil());
			return;
		}
		if (!operational()) {
			reject(m, "NOT_OPERATIONAL", p.status().name());
			return;
		}
		Commitment existing = find(m.requestId());
		if (existing != null) {
			existing.version = m.assignmentVersion();
			existing.urgent = existing.urgent || br.urgent();
			if (br.urgent() && !existing.active) {
				commitments.remove(existing);
				commitments.add(insertionIndex(), existing);
			}
			acceptAward(m, existing, "re-prioritised my existing assignment");
			return;
		}
		if (commitments.size() >= cfg.maxCommitments()) {
			reject(m, "BUSY", "accepted other work since bidding");
			return;
		}
		Arrival a = estimate(m.requestId(), br.node(), br.expR(), br.expS(), br.urgent());
		if (a.tick() > br.windowEnd()) {
			reject(m, "NO_LONGER_FEASIBLE", "ETA now " + a.tick() + " > window end " + br.windowEnd());
			return;
		}
		if (a.tick() > br.eta() + ETA_DEGRADATION_TOLERANCE) {
			// Another award was accepted since this bid: the bid's ETA no longer holds.
			reject(m, "ETA_DEGRADED", "bid ETA " + br.eta() + " but ETA is now " + a.tick()
					+ " after accepting other work; another truck may serve sooner");
			return;
		}
		Commitment c = new Commitment(m.requestId(), br.neighbourhoodId(), br.node(), m.getSender(), m.revision(),
				m.assignmentVersion(), br.expR(), br.expS(), br.windowEnd(), br.urgent(), a.tick());
		if (br.urgent()) {
			commitments.add(insertionIndex(), c);
		} else {
			commitments.add(c);
		}
		acceptAward(m, c, String.format(Locale.ROOT, "re-check passed: ETA %d <= %d, %d job(s) queued", a.tick(),
				br.windowEnd(), commitments.size()));
	}

	private int insertionIndex() {
		return !commitments.isEmpty() && commitments.get(0).active ? 1 : 0;
	}

	private void acceptAward(AclMessage m, Commitment c, String reason) {
		Map<String, Arrival> eta = project(jobs()).arrivals();
		Arrival own = eta.get(c.requestId);
		c.eta = own == null ? c.eta : own.tick();
		replyTo(m, message(MessageType.ACCEPT, COLLECTION, COLLECTOR)
				.request(m.requestId(), m.revision(), m.assignmentVersion())
				.content(new Content.Accept(c.eta, commitments.indexOf(c))), COLLECTOR);
		handled(m, Status.PROCESSED, "award accepted v" + m.assignmentVersion());
		decide("accept " + c.requestId + " v" + c.version, reason);
		reviseEtas(eta, c.requestId);
	}

	/** Informs neighbourhoods whose ETA moved by 5+ minutes (e.g. after an urgent insertion). */
	private void reviseEtas(Map<String, Arrival> eta, String except) {
		for (Commitment o : commitments) {
			Arrival a = eta.get(o.requestId);
			if (a == null || o.requestId.equals(except) || o.active) {
				continue;
			}
			if (Math.abs(a.tick() - o.eta) >= 5) {
				o.eta = a.tick();
				sendTo(message(MessageType.STATUS_UPDATE, COLLECTION, COLLECTOR).conversationId(o.requestId)
						.request(o.requestId, o.revision, o.version)
						.content(new Content.Status("ETA_REVISED", o.eta, p.node(), "plan changed")), o.neighbourhood,
						COLLECTOR);
			}
		}
	}

	private void onCancelFromNeighbourhood(AclMessage m) {
		Commitment c = find(m.requestId());
		if (c == null) {
			bids.remove(m.requestId());
			handled(m, Status.PROCESSED, "nothing to cancel");
			return;
		}
		if (c.version != m.assignmentVersion()) {
			handled(m, Status.STALE, "cancel for version " + m.assignmentVersion() + ", mine is v" + c.version);
			return;
		}
		if (c.active) {
			replyTo(m, message(MessageType.STATUS_UPDATE, COLLECTION, COLLECTOR)
					.request(m.requestId(), m.revision(), m.assignmentVersion())
					.content(new Content.Status("CANCEL_REFUSED_LOADING", -1, p.node(), "already loading")),
					COLLECTOR);
			handled(m, Status.PROCESSED, "cannot cancel: loading in progress");
			return;
		}
		commitments.remove(c);
		replyTo(m, message(MessageType.STATUS_UPDATE, COLLECTION, COLLECTOR)
				.request(m.requestId(), m.revision(), m.assignmentVersion())
				.content(new Content.Status("CANCEL_ACK", -1, p.node(), null)), COLLECTOR);
		handled(m, Status.PROCESSED, "commitment cancelled");
		decide("drop " + c.requestId, "cancelled by " + c.neighbourhoodId + ": " + m.content().summary());
	}

	// ---------------------------------------------------------------------- facility slots

	private SlotNegotiation negotiationFor(String conversation) {
		return negotiations.values().stream().filter(n -> n.conversation.equals(conversation)).findFirst()
				.orElse(null);
	}

	private AclMessage.Builder slotMsg(MessageType type, Performative perf, String conversation) {
		return message(type, perf, PROCESSING, TRANSPORTER).conversationId(conversation).request(conversation, 0, 0);
	}

	private void onSlotOffer(AclMessage m) {
		SlotNegotiation neg = negotiationFor(m.conversationId());
		Content.SlotOffer o = m.contentAs(Content.SlotOffer.class);
		if (neg == null || neg.state != SlotState.COLLECTING) {
			handled(m, Status.STALE, "offer for a negotiation that is closed");
			replyTo(m, slotMsg(MessageType.FACILITY_SLOT_CANCEL, Performative.REJECT_PROPOSAL, m.conversationId())
					.content(new Content.SlotCancel(o.reservationId(), "NOT_NEEDED", null)), TRANSPORTER);
			return;
		}
		neg.offers.add(m);
		handled(m, Status.PROCESSED, "offer collected");
	}

	private void onSlotConfirm(AclMessage m) {
		Content.SlotConfirm c = m.contentAs(Content.SlotConfirm.class);
		Reservation existing = reservations.get(c.reservationId());
		if (existing != null) {
			reservations.put(c.reservationId(), new Reservation(existing.id(), existing.facilityId(), existing.node(),
					existing.type(), c.quantityKg(), c.startTick(), c.endTick(), existing.facility(),
					existing.conversation()));
			handled(m, Status.PROCESSED, "reservation re-timed by facility");
			return;
		}
		SlotNegotiation neg = negotiationFor(m.conversationId());
		if (neg == null || neg.state != SlotState.AWAITING_CONFIRM || neg.chosen == null
				|| !neg.chosen.contentAs(Content.SlotOffer.class).reservationId().equals(c.reservationId())) {
			handled(m, Status.STALE, "confirmation for a slot I no longer want");
			replyTo(m, slotMsg(MessageType.FACILITY_SLOT_CANCEL, Performative.CANCEL, m.conversationId())
					.content(new Content.SlotCancel(c.reservationId(), "NOT_NEEDED", null)), TRANSPORTER);
			return;
		}
		Content.SlotOffer o = neg.chosen.contentAs(Content.SlotOffer.class);
		String node = ctx.config().facility(o.facilityId()).node();
		reservations.put(c.reservationId(), new Reservation(c.reservationId(), o.facilityId(), node, o.wasteType(),
				c.quantityKg(), c.startTick(), c.endTick(), m.getSender(), neg.conversation));
		negotiations.remove(neg.type);
		handled(m, Status.PROCESSED, "reservation confirmed");
		decide("reserved unloading " + c.reservationId(), String.format(Locale.ROOT,
				"%s bay %d ticks %d-%d for %.0f kg %s", o.facilityId(), c.bay(), c.startTick(), c.endTick(),
				c.quantityKg(), o.wasteType()));
	}

	private void onSlotCancel(AclMessage m) {
		Content.SlotCancel c = m.contentAs(Content.SlotCancel.class);
		Reservation r = reservations.remove(c.reservationId());
		SlotNegotiation neg = negotiationFor(m.conversationId());
		if (r != null) {
			handled(m, Status.PROCESSED, "reservation withdrawn by facility: " + c.reason());
			decide("re-plan unloading", "facility withdrew " + r.id() + " (" + c.reason() + ")");
		} else if (neg != null && neg.chosen != null
				&& neg.chosen.contentAs(Content.SlotOffer.class).reservationId().equals(c.reservationId())) {
			negotiations.remove(neg.type);
			handled(m, Status.PROCESSED, "slot acceptance refused: " + c.reason());
			decide("re-request unloading slot", "facility refused acceptance (" + c.reason() + ")");
		} else {
			handled(m, Status.STALE, "cancel for an unknown reservation");
		}
	}

	private void cancelReservation(Reservation r, String reason) {
		sendTo(slotMsg(MessageType.FACILITY_SLOT_CANCEL, Performative.CANCEL, r.conversation())
				.content(new Content.SlotCancel(r.id(), reason, null)), r.facility(), TRANSPORTER);
	}

	private void manageSlotNegotiations() {
		int now = tick();
		for (WasteType type : WasteType.values()) {
			SlotNegotiation neg = negotiations.get(type);
			if (neg != null) {
				switch (neg.state) {
				case COLLECTING -> {
					if (now >= neg.deadline) {
						chooseOffer(neg);
					}
				}
				case AWAITING_CONFIRM -> {
					if (now > neg.confirmBy) {
						negotiations.remove(type);
						decide("slot confirmation missing", "no confirmation by tick " + neg.confirmBy + "; will retry");
					}
				}
				case RETRY -> {
					if (now >= neg.retryAt) {
						negotiations.remove(type);
					}
				}
				}
			}
			if (operational() && !negotiations.containsKey(type) && !hasReservation(type)) {
				String why = unloadReason(type);
				if (why != null) {
					requestSlot(type, why);
				}
			}
		}
	}

	private void chooseOffer(SlotNegotiation neg) {
		List<AclMessage> offers = new ArrayList<>(neg.offers);
		offers.removeIf(o -> o.contentAs(Content.SlotOffer.class).expiresAt() < tick());
		if (offers.isEmpty()) {
			neg.state = SlotState.RETRY;
			neg.retryAt = tick() + proto.slotRetryBackoffTicks();
			decide("no unloading slot obtained for " + neg.type, "no valid offer; retry at tick " + neg.retryAt);
			return;
		}
		offers.sort(Comparator.comparingInt((AclMessage o) -> o.contentAs(Content.SlotOffer.class).startTick())
				.thenComparing(o -> o.contentAs(Content.SlotOffer.class).facilityId()));
		AclMessage best = offers.get(0);
		Content.SlotOffer o = best.contentAs(Content.SlotOffer.class);
		replyTo(best, slotMsg(MessageType.FACILITY_SLOT_ACCEPT, Performative.ACCEPT_PROPOSAL, neg.conversation)
				.replyWith(o.reservationId()).content(new Content.SlotAccept(o.reservationId())), TRANSPORTER);
		for (AclMessage other : offers.subList(1, offers.size())) {
			replyTo(other, slotMsg(MessageType.FACILITY_SLOT_CANCEL, Performative.REJECT_PROPOSAL, neg.conversation)
					.content(new Content.SlotCancel(other.contentAs(Content.SlotOffer.class).reservationId(),
							"BETTER_OFFER", o.reservationId())), TRANSPORTER);
		}
		neg.chosen = best;
		neg.state = SlotState.AWAITING_CONFIRM;
		neg.confirmBy = tick() + 2;
		decide("accept unloading offer " + o.reservationId(), "earliest start " + o.startTick() + " among "
				+ offers.size() + " offer(s)");
	}

	private boolean hasReservation(WasteType t) {
		return reservations.values().stream().anyMatch(r -> r.type() == t);
	}

	/** Returns why the compartment should be emptied now, or null. */
	private String unloadReason(WasteType type) {
		if (p == null) {
			return null;
		}
		double l = p.load().get(type);
		double cap = cfg.capacity(type);
		if (l <= 1) {
			return null;
		}
		if (l >= proto.unloadFillFraction() * cap) {
			return String.format(Locale.ROOT, "%s compartment %.0f%% full", type, 100 * l / cap);
		}
		boolean noWork = coordinated ? commitments.isEmpty() : false;
		if (noWork && l >= proto.minUnloadKg()) {
			return "no pending collections and " + kg(l) + " " + type + " on board";
		}
		if (tick() >= ctx.config().durationMinutes() - proto.endOfShiftUnloadMinutes()
				&& (noWork || !coordinated)) {
			return "end of shift approaching";
		}
		if (coordinated) {
			Commitment next = commitments.stream().filter(c -> !c.active).findFirst().orElse(null);
			if (next != null && l + next.exp(type) > cap && l >= 0.3 * cap) {
				return "next job (" + next.requestId + ") would not fit in the " + type + " compartment";
			}
		}
		return null;
	}

	private void requestSlot(WasteType type, String why) {
		String conv = String.format(Locale.ROOT, "%s-S%03d", id, ++slotSeq);
		double qty = p.load().get(type);
		FacilityConfig nearest = nearestFacility(type, startNode());
		int earliest = tick() + (nearest == null ? 0 : ctx.travelMinutes(ctx.network().km(startNode(), nearest.node())));
		String role = type == WasteType.RECYCLABLE ? RECYCLER : DISPOSAL_OPERATOR;
		negotiations.put(type, new SlotNegotiation(conv, type, qty, tick() + 1));
		broadcastToRole(slotMsg(MessageType.FACILITY_SLOT_REQUEST, Performative.CFP, conv).replyWith(conv)
				.replyBy(tick() + 1).content(new Content.SlotRequest(id, type, qty, earliest)), PROCESSING, role,
				TRANSPORTER);
		decide("request unloading slot for " + kg(qty) + " " + type, why);
	}

	private FacilityConfig nearestFacility(WasteType type, String from) {
		return ctx.config().facilities().stream().filter(f -> f.accepts().contains(type))
				.min(Comparator.comparingDouble((FacilityConfig f) -> ctx.network().km(from, f.node()))
						.thenComparing(FacilityConfig::id))
				.orElse(null);
	}

	// ---------------------------------------------------------------------- physical decisions

	private String startNode() {
		return p.node() != null ? p.node() : p.nextNode();
	}

	private void moveTo(String node, String why) {
		env().submit(this, new TruckAction.MoveTo(node));
		if (!node.equals(lastTarget)) {
			lastTarget = node;
			decide("drive to " + node, why);
		}
	}

	private void decideAction() {
		if (!operational() || busyPhysically()) {
			return;
		}
		// 1. confirmed unloading reservation with waste of that type on board
		Reservation r = reservations.values().stream().filter(x -> p.load().get(x.type()) > 1)
				.min(Comparator.comparingInt(Reservation::start).thenComparing(Reservation::id)).orElse(null);
		for (Reservation stale : List.copyOf(reservations.values())) {
			if (p.load().get(stale.type()) <= 1) {
				reservations.remove(stale.id());
				cancelReservation(stale, "NOTHING_TO_UNLOAD");
			}
		}
		if (r != null) {
			if (r.node().equals(p.node())) {
				env().submit(this, new TruckAction.JoinQueue(r.facilityId(), r.id()));
				lastTarget = null;
			} else {
				moveTo(r.node(), "unloading reservation " + r.id() + " at " + r.facilityId());
			}
			return;
		}
		// 2. compartment blocked while a slot is being negotiated: pre-position at the facility
		for (SlotNegotiation neg : negotiations.values()) {
			double l = p.load().get(neg.type);
			boolean blocked = l >= 0.95 * cfg.capacity(neg.type) || (coordinated && commitments.isEmpty())
					|| !coordinated;
			if (blocked) {
				FacilityConfig f = nearestFacility(neg.type, startNode());
				if (f != null && !f.node().equals(p.node())) {
					moveTo(f.node(), "pre-positioning while negotiating an unloading slot for " + neg.type);
				}
				return;
			}
		}
		// 3. coordinated: serve the first commitment
		if (coordinated && !commitments.isEmpty()) {
			Commitment c = commitments.get(0);
			if (c.node.equals(p.node())) {
				env().submit(this, new TruckAction.StartLoading(c.neighbourhoodId, c.requestId, c.version));
				lastTarget = null;
			} else {
				moveTo(c.node, "commitment " + c.requestId + " for " + c.neighbourhoodId);
				if (!c.notified) {
					c.notified = true;
					int eta = tick() + ctx.travelMinutes(ctx.network().km(startNode(), c.node)
							+ (p.node() == null ? p.kmToNext() : 0));
					c.eta = eta;
					sendTo(message(MessageType.STATUS_UPDATE, COLLECTION, COLLECTOR).conversationId(c.requestId)
							.request(c.requestId, c.revision, c.version)
							.content(new Content.Status("EN_ROUTE", eta, p.node(), null)), c.neighbourhood, COLLECTOR);
				}
			}
			return;
		}
		// 4. fixed plan: cyclic route
		if (!coordinated && !cfg.fixedRoute().isEmpty()) {
			String nId = cfg.fixedRoute().get(routeIndex % cfg.fixedRoute().size());
			String node = ctx.config().neighbourhood(nId).node();
			if (node.equals(p.node())) {
				env().submit(this, new TruckAction.StartLoading(nId, "STANDING-" + id, 0));
				lastTarget = null;
			} else {
				moveTo(node, "fixed route stop " + (routeIndex % cfg.fixedRoute().size() + 1) + " of "
						+ cfg.fixedRoute());
			}
		}
	}

	// ---------------------------------------------------------------------- local planning

	record Job(String requestId, String node, double expR, double expS) {
	}

	record Arrival(int tick, double collectR, double collectS, double extraKm) {
	}

	record Projection(Map<String, Arrival> arrivals, double km) {
	}

	private Commitment find(String requestId) {
		return commitments.stream().filter(c -> c.requestId.equals(requestId)).findFirst().orElse(null);
	}

	private List<Job> jobs() {
		return commitments.stream().filter(c -> !c.active).map(c -> new Job(c.requestId, c.node, c.expR, c.expS))
				.toList();
	}

	/** Estimated arrival and collectable quantity for a (possibly new) job. */
	private Arrival estimate(String requestId, String node, double r, double s, boolean urgent) {
		List<Job> base = new ArrayList<>(jobs());
		base.removeIf(j -> j.requestId().equals(requestId));
		double baseKm = project(base).km();
		List<Job> with = new ArrayList<>(base);
		Job job = new Job(requestId, node, r, s);
		if (urgent) {
			with.add(0, job);
		} else {
			with.add(job);
		}
		Projection pr = project(with);
		Arrival a = pr.arrivals().get(requestId);
		return new Arrival(a.tick(), a.collectR(), a.collectS(), Math.max(0, pr.km() - baseKm));
	}

	/**
	 * Simulates this truck's own plan from its current physical state: finish the current
	 * activity, perform confirmed unloading reservations, then the jobs in order, inserting
	 * an unloading detour when a job would not fit.
	 */
	private Projection project(List<Job> jobs) {
		String pos = startNode();
		int t = tick() + (p.node() != null ? 0 : ctx.travelMinutes(p.kmToNext()));
		double km = p.node() != null ? 0 : p.kmToNext();
		double loadR = p.load().recyclable();
		double loadS = p.load().residual();
		double capR = cfg.recyclableCapacityKg();
		double capS = cfg.residualCapacityKg();
		double rate = cfg.loadingRateKgPerMin();
		switch (p.status()) {
		case LOADING -> {
			Commitment act = commitments.stream().filter(c -> c.active).findFirst().orElse(null);
			double got = p.load().total() - loadAtLoadingStart.total();
			double exp = act == null ? got : act.expR + act.expS;
			double rem = Math.max(0, exp - got);
			t += 1 + (int) Math.ceil(rem / rate);
			if (act != null && exp > 0) {
				loadR = Math.min(capR, loadR + rem * act.expR / exp);
				loadS = Math.min(capS, loadS + rem * act.expS / exp);
			}
		}
		case UNLOADING -> t += p.unloadingRemaining() - unloadMinutes(pos); // reservation loop adds full time
		case QUEUED -> t += unloadMinutes(pos); // expected wait for a bay
		case BROKEN -> t = Math.max(t, p.brokenUntil());
		case UNAVAILABLE -> t = Math.max(t, cfg.availableFromTick());
		default -> {
		}
		}
		for (Reservation r : reservations.values().stream().sorted(Comparator.comparingInt(Reservation::start))
				.toList()) {
			if (p.load().get(r.type()) <= 1) {
				continue;
			}
			km += ctx.network().km(pos, r.node());
			t += ctx.travelMinutes(ctx.network().km(pos, r.node()));
			t = Math.max(t, r.start()) + unloadMinutes(r.node());
			if (r.type() == WasteType.RECYCLABLE) {
				loadR = Math.max(0, loadR - r.qty());
			} else {
				loadS = Math.max(0, loadS - r.qty());
			}
			pos = r.node();
		}
		Map<String, Arrival> arrivals = new LinkedHashMap<>();
		for (Job j : jobs) {
			for (WasteType type : WasteType.values()) {
				double l = type == WasteType.RECYCLABLE ? loadR : loadS;
				double cap = cfg.capacity(type);
				double exp = type == WasteType.RECYCLABLE ? j.expR() : j.expS();
				if (l + exp > cap && l >= 0.3 * cap) {
					FacilityConfig f = nearestFacility(type, pos);
					if (f != null) {
						km += ctx.network().km(pos, f.node());
						t += ctx.travelMinutes(ctx.network().km(pos, f.node())) + f.unloadMinutes();
						pos = f.node();
						if (type == WasteType.RECYCLABLE) {
							loadR = 0;
						} else {
							loadS = 0;
						}
					}
				}
			}
			double d = ctx.network().km(pos, j.node());
			km += d;
			t += ctx.travelMinutes(d);
			double takeR = Math.max(0, Math.min(j.expR(), capR - loadR));
			double takeS = Math.max(0, Math.min(j.expS(), capS - loadS));
			arrivals.put(j.requestId(), new Arrival(t, takeR, takeS, d));
			t += cfg.serviceSetupMinutes() + (int) Math.ceil((takeR + takeS) / rate);
			loadR += takeR;
			loadS += takeS;
			pos = j.node();
		}
		return new Projection(arrivals, km);
	}

	private int unloadMinutes(String node) {
		return ctx.config().facilities().stream().filter(f -> f.node().equals(node)).mapToInt(FacilityConfig::unloadMinutes)
				.findFirst().orElse(6);
	}

	// ---------------------------------------------------------------------- inspector view

	@Override
	public AgentView view() {
		Map<String, String> obs = new LinkedHashMap<>();
		if (p != null) {
			obs.put("status", p.status().name());
			obs.put("position", p.node() != null ? p.node() : "between nodes, next " + p.nextNode());
			obs.put("destination", p.destination() == null ? "-" : p.destination());
			obs.put("odometer", String.format(Locale.ROOT, "%.1f km", p.odometerKm()));
			if (p.status() == TruckStatus.BROKEN) {
				obs.put("repair at", "tick " + p.brokenUntil());
			}
		}
		obs.put("mode", coordinated ? "coordinated (bidding)" : "fixed route " + cfg.fixedRoute());
		obs.put("jobs done by neighbourhood", jobsByNeighbourhood.toString());
		obs.put("delivered", delivered.toString());
		List<String> commits = new ArrayList<>();
		for (Commitment c : commitments) {
			commits.add(String.format(Locale.ROOT, "%s %s v%d ETA %d%s%s", c.requestId, c.neighbourhoodId, c.version,
					c.eta, c.urgent ? " URGENT" : "", c.active ? " (loading)" : ""));
		}
		reservations.values().forEach(r -> commits.add(String.format(Locale.ROOT, "slot %s at %s ticks %d-%d %.0f kg %s",
				r.id(), r.facilityId(), r.start(), r.end(), r.qty(), r.type())));
		negotiations.values().forEach(n -> commits.add("negotiating " + n.type + " slot (" + n.conversation + ", "
				+ n.state + ")"));
		bids.values().forEach(b -> commits.add("bid (not a commitment) " + b.requestId() + " r" + b.revision()
				+ " ETA " + b.eta() + " valid until " + b.validUntil()));
		String load = p == null ? "-"
				: String.format(Locale.ROOT, "R %.0f/%.0f kg, W %.0f/%.0f kg", p.load().recyclable(),
						cfg.recyclableCapacityKg(), p.load().residual(), cfg.residualCapacityKg());
		String state = p == null ? "-" : p.status().name() + (commitments.isEmpty() ? "" : ", " + commitments.size()
				+ " job(s)");
		return new AgentView(id, "Truck - " + cfg.name(), roles(), state, obs, load, commits, recentDecisions(12),
				recentReceived(12));
	}
}
