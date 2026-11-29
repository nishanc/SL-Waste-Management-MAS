package lk.cleanlanka.mas.agents;

import java.util.ArrayList;
import java.util.Comparator;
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
import lk.cleanlanka.mas.config.ScenarioConfig.ProtocolConfig;
import lk.cleanlanka.mas.model.WasteType;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.AgentView;
import lk.cleanlanka.mas.sim.Perception.FacilityPerception;
import lk.cleanlanka.mas.sim.Perception.QueuedTruck;
import lk.cleanlanka.mas.sim.Phase;
import lk.cleanlanka.mas.sim.PhysicalEvent;
import lk.cleanlanka.mas.sim.RunContext;
import lk.cleanlanka.mas.sim.WasteEnvironment;
import madkit.kernel.AgentAddress;

import static lk.cleanlanka.mas.sim.CleanLankaOrganization.MONITORING;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.OBSERVER;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.PROCESSING;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.REPORTER;

/**
 * A receiving facility: role {@code processing/recycler} (recycling facility) or
 * {@code processing/disposal_operator} (residual-waste facility), plus
 * {@code monitoring/reporter}.
 * <p>
 * <b>Objective:</b> a feasible unloading schedule within receiving capacity and bay
 * limits. It offers bay-time slots with an explicit expiry; an offer becomes a
 * reservation only after FACILITY_SLOT_ACCEPT and FACILITY_SLOT_CONFIRM. Offered and
 * confirmed quantities both count against the remaining capacity, so capacity is never
 * over-committed. Delivery to the recycling facility is recorded as a receipt, not as
 * proof of recycling.
 */
public final class FacilityAgent extends CleanLankaAgent {

	private final FacilityConfig cfg;
	private final ProtocolConfig proto;
	private final String role;
	private int bays;
	private int restoreAt = -1;
	private double received;
	private List<QueuedTruck> queueSeen = List.of();
	private int resSeq;
	private final Map<String, Res> reservations = new TreeMap<>();

	enum ResStatus {
		OFFERED, CONFIRMED, IN_PROGRESS, DONE, CANCELLED, EXPIRED
	}

	static final class Res {
		final String id;
		final String truckId;
		final AgentAddress truck;
		final String conversation;
		final WasteType type;
		final double qty;
		int start;
		int end;
		int bay;
		int expiresAt;
		ResStatus status = ResStatus.OFFERED;

		Res(String id, String truckId, AgentAddress truck, String conversation, WasteType type, double qty, int start,
				int end, int bay, int expiresAt) {
			this.id = id;
			this.truckId = truckId;
			this.truck = truck;
			this.conversation = conversation;
			this.type = type;
			this.qty = qty;
			this.start = start;
			this.end = end;
			this.bay = bay;
			this.expiresAt = expiresAt;
		}

		boolean holdsCapacity() {
			return status == ResStatus.OFFERED || status == ResStatus.CONFIRMED || status == ResStatus.IN_PROGRESS;
		}
	}

	public FacilityAgent(FacilityConfig cfg, RunContext ctx) {
		super(cfg.id(), ctx);
		this.cfg = cfg;
		this.proto = ctx.protocol();
		this.role = cfg.role();
		this.bays = cfg.bays();
	}

	@Override
	protected Phase myPhase() {
		return Phase.FACILITIES;
	}

	@Override
	protected void setupRoles() {
		joinRole(PROCESSING, role);
		joinRole(MONITORING, REPORTER);
	}

	private WasteEnvironment env() {
		return getEnvironment();
	}

	// ====================================================================== behaviour

	/** Activated once per tick in {@link Phase#FACILITIES}. */
	public void facilityPhase() {
		FacilityPerception fp = env().perceive(this);
		received = fp.receivedKg();
		queueSeen = fp.queue();
		boolean baysChanged = false;
		for (PhysicalEvent e : fp.events()) {
			switch (e) {
			case PhysicalEvent.UnloadingStarted us -> setStatus(us.reservationId(), ResStatus.IN_PROGRESS);
			case PhysicalEvent.UnloadingFinished uf -> setStatus(uf.reservationId(), ResStatus.DONE);
			case PhysicalEvent.UnloadingAborted ua -> setStatus(ua.reservationId(), ResStatus.CANCELLED);
			case PhysicalEvent.QueueLeft ql -> {
				Res r = reservations.get(ql.reservationId());
				if (r != null && r.status == ResStatus.CONFIRMED) {
					r.status = ResStatus.CANCELLED;
				}
			}
			case PhysicalEvent.BaysChanged bc -> {
				bays = bc.bays();
				restoreAt = bc.restoreAtTick();
				baysChanged = true;
			}
			default -> {
			}
			}
		}
		for (AclMessage m : takeEligibleMessages()) {
			handle(m);
		}
		expireOffers();
		handleNoShows();
		if (baysChanged) {
			replanAfterBayChange();
		}
	}

	private void setStatus(String resId, ResStatus s) {
		Res r = reservations.get(resId);
		if (r != null) {
			r.status = s;
		}
	}

	private void handle(AclMessage m) {
		switch (m.type()) {
		case FACILITY_SLOT_REQUEST -> onSlotRequest(m);
		case FACILITY_SLOT_ACCEPT -> onSlotAccept(m);
		case FACILITY_SLOT_CANCEL -> onSlotCancelFromTruck(m);
		case NOT_UNDERSTOOD -> handled(m, Status.PROCESSED, "peer did not understand: " + m.content().summary());
		default -> notUnderstood(m, PROCESSING, role, "a facility does not handle " + m.type());
		}
	}

	private double committedKg() {
		return reservations.values().stream().filter(Res::holdsCapacity).filter(r -> r.status != ResStatus.DONE)
				.mapToDouble(r -> r.qty).sum();
	}

	private double remainingCapacity() {
		return cfg.capacityKg() - received - committedKg();
	}

	private AclMessage.Builder slotMsg(MessageType type, Performative p, String conversation) {
		return message(type, p, PROCESSING, role).conversationId(conversation).request(conversation, 0, 0);
	}

	private void onSlotRequest(AclMessage m) {
		Content.SlotRequest req = m.contentAs(Content.SlotRequest.class);
		if (tick() > m.replyByTick()) {
			handled(m, Status.EXPIRED, "request deadline passed");
			return;
		}
		if (!cfg.accepts().contains(req.wasteType())) {
			refuse(m, "TYPE_NOT_ACCEPTED", cfg.id() + " accepts " + cfg.accepts());
			return;
		}
		double remaining = remainingCapacity();
		double qty = Math.min(req.quantityKg(), remaining);
		if (qty < Math.min(proto.minUsefulCollectKg(), req.quantityKg()) || qty <= 0) {
			refuse(m, "CAPACITY_EXHAUSTED", String.format(Locale.ROOT, "%.0f kg left of %.0f kg", Math.max(0,
					remaining), cfg.capacityKg()));
			return;
		}
		int[] slot = findSlot(Math.max(tick(), req.earliestArrivalTick()), null);
		if (slot == null) {
			refuse(m, "NO_BAY_TIME", "no bay free within the planning horizon");
			return;
		}
		String resId = String.format(Locale.ROOT, "%s-RES%03d", id, ++resSeq);
		int expires = tick() + proto.offerValidityTicks();
		Res r = new Res(resId, req.truckId(), m.getSender(), m.conversationId(), req.wasteType(), qty, slot[0],
				slot[0] + cfg.unloadMinutes(), slot[1], expires);
		reservations.put(resId, r);
		replyTo(m, slotMsg(MessageType.FACILITY_SLOT_OFFER, Performative.PROPOSE, m.conversationId())
				.replyWith(resId).replyBy(expires).content(new Content.SlotOffer(resId, id, req.wasteType(), qty,
						r.start, r.end, r.bay, expires)),
				role);
		handled(m, Status.PROCESSED, "offer " + resId);
		ctx.recorder().event(EventType.RESERVATION_OFFERED, List.of(id, req.truckId()),
				Map.of("reservation", resId, "start", r.start, "qty", qty, "expiresAt", expires),
				id + " offered " + resId + " to " + req.truckId());
		decide("offer slot " + resId + " to " + req.truckId(), String.format(Locale.ROOT,
				"bay %d free at tick %d; %.0f kg fits (%.0f kg capacity left before this offer)%s", r.bay, r.start,
				qty, remaining, qty < req.quantityKg() ? " - PARTIAL quantity" : ""));
	}

	private void refuse(AclMessage m, String reason, String detail) {
		replyTo(m, slotMsg(MessageType.DECLINE, Performative.REFUSE, m.conversationId())
				.content(new Content.Decline(reason, detail)), role);
		handled(m, Status.PROCESSED, "refused: " + reason);
		decide("refuse slot request from " + m.senderId(), reason + " - " + detail);
	}

	private void onSlotAccept(AclMessage m) {
		Content.SlotAccept a = m.contentAs(Content.SlotAccept.class);
		Res r = reservations.get(a.reservationId());
		if (r == null || !r.truckId.equals(m.senderId())) {
			handled(m, Status.STALE, "unknown reservation");
			replyTo(m, slotMsg(MessageType.FACILITY_SLOT_CANCEL, Performative.FAILURE, m.conversationId())
					.content(new Content.SlotCancel(a.reservationId(), "UNKNOWN_RESERVATION", null)), role);
			return;
		}
		if (r.status != ResStatus.OFFERED || tick() > r.expiresAt) {
			boolean expired = r.status == ResStatus.EXPIRED || tick() > r.expiresAt;
			if (r.status == ResStatus.OFFERED) {
				r.status = ResStatus.EXPIRED;
			}
			handled(m, expired ? Status.EXPIRED : Status.STALE,
					"offer " + r.id + " is " + r.status + " (expired at " + r.expiresAt + ")");
			replyTo(m, slotMsg(MessageType.FACILITY_SLOT_CANCEL, Performative.FAILURE, m.conversationId())
					.content(new Content.SlotCancel(r.id, expired ? "OFFER_EXPIRED" : "OFFER_WITHDRAWN",
							"expired at tick " + r.expiresAt)),
					role);
			return;
		}
		r.status = ResStatus.CONFIRMED;
		env().issueUnloadPass(this, r.id, r.truckId, r.type, r.qty, r.start);
		replyTo(m, slotMsg(MessageType.FACILITY_SLOT_CONFIRM, Performative.CONFIRM, m.conversationId())
				.content(new Content.SlotConfirm(r.id, r.start, r.end, r.bay, r.qty)), role);
		handled(m, Status.PROCESSED, "reservation confirmed");
		ctx.recorder().event(EventType.RESERVATION_CONFIRMED, List.of(id, r.truckId),
				Map.of("reservation", r.id, "start", r.start, "bay", r.bay, "qty", r.qty),
				id + " confirmed " + r.id + " for " + r.truckId);
	}

	private void onSlotCancelFromTruck(AclMessage m) {
		Content.SlotCancel c = m.contentAs(Content.SlotCancel.class);
		Res r = reservations.get(c.reservationId());
		if (r == null || !(r.status == ResStatus.OFFERED || r.status == ResStatus.CONFIRMED)) {
			handled(m, Status.STALE, "reservation already closed");
			return;
		}
		if (r.status == ResStatus.CONFIRMED && !env().revokeUnloadPass(this, r.id)) {
			handled(m, Status.PROCESSED, "cannot cancel: unloading in progress");
			return;
		}
		r.status = ResStatus.CANCELLED;
		handled(m, Status.PROCESSED, "released by truck (" + m.performative().fipaName() + ")");
		ctx.recorder().event(EventType.RESERVATION_CANCELLED, List.of(id, r.truckId),
				Map.of("reservation", r.id, "reason", c.reason()), id + " released " + r.id + " (" + c.reason() + ")");
	}

	private void expireOffers() {
		for (Res r : reservations.values()) {
			if (r.status == ResStatus.OFFERED && tick() > r.expiresAt) {
				r.status = ResStatus.EXPIRED;
				ctx.recorder().event(EventType.RESERVATION_EXPIRED, List.of(id, r.truckId),
						Map.of("reservation", r.id), id + " offer " + r.id + " expired unaccepted");
			}
		}
	}

	private void handleNoShows() {
		for (Res r : reservations.values()) {
			boolean present = queueSeen.stream().anyMatch(q -> q.reservationId().equals(r.id));
			if (r.status == ResStatus.CONFIRMED && !present && tick() > r.start + proto.facilityNoShowGraceTicks()) {
				withdraw(r, "NO_SHOW", "not arrived by tick " + (r.start + proto.facilityNoShowGraceTicks()));
			}
		}
	}

	private void withdraw(Res r, String reason, String detail) {
		if (!env().revokeUnloadPass(this, r.id)) {
			return;
		}
		r.status = ResStatus.CANCELLED;
		sendTo(slotMsg(MessageType.FACILITY_SLOT_CANCEL, Performative.FAILURE, r.conversation)
				.content(new Content.SlotCancel(r.id, reason, detail)), r.truck, role);
		ctx.recorder().event(EventType.RESERVATION_CANCELLED, List.of(id, r.truckId),
				Map.of("reservation", r.id, "reason", reason), id + " withdrew " + r.id + " (" + reason + ")");
		decide("withdraw " + r.id, reason + ": " + detail);
	}

	/**
	 * After a bay reduction, re-slots confirmed reservations of trucks that are not yet at
	 * the facility. A reservation that can keep its start (within 5 minutes) is re-timed
	 * with a new FACILITY_SLOT_CONFIRM; otherwise it is withdrawn and the truck renegotiates.
	 */
	private void replanAfterBayChange() {
		statusToObservers("BAYS_CHANGED", bays + " of " + cfg.bays() + " bays"
				+ (restoreAt >= 0 ? " until tick " + restoreAt : ""));
		decide("re-plan reservations", "available bays now " + bays + (restoreAt >= 0 ? " until tick " + restoreAt
				: ""));
		List<Res> movable = reservations.values().stream()
				.filter(r -> r.status == ResStatus.CONFIRMED || r.status == ResStatus.OFFERED)
				.filter(r -> queueSeen.stream().noneMatch(q -> q.reservationId().equals(r.id)))
				.sorted(Comparator.comparingInt((Res r) -> r.start).thenComparing(r -> r.id)).toList();
		for (Res r : movable) {
			int oldStart = r.start;
			ResStatus saved = r.status;
			r.status = ResStatus.CANCELLED; // exclude itself while searching
			int[] slot = findSlot(Math.max(tick(), oldStart), null);
			r.status = saved;
			if (slot != null && slot[0] <= oldStart + 5) {
				if (slot[0] != r.start || slot[1] != r.bay) {
					r.start = slot[0];
					r.end = slot[0] + cfg.unloadMinutes();
					r.bay = slot[1];
					if (r.status == ResStatus.CONFIRMED) {
						sendTo(slotMsg(MessageType.FACILITY_SLOT_CONFIRM, Performative.CONFIRM, r.conversation)
								.content(new Content.SlotConfirm(r.id, r.start, r.end, r.bay, r.qty)), r.truck, role);
					}
				}
			} else if (r.status == ResStatus.CONFIRMED) {
				withdraw(r, "BAY_REDUCTION", slot == null ? "no bay time" : "earliest start now " + slot[0]);
			} else {
				r.status = ResStatus.EXPIRED;
			}
		}
	}

	private void statusToObservers(String state, String detail) {
		broadcastToRole(message(MessageType.STATUS_UPDATE, MONITORING, REPORTER).conversationId(id + "-status")
				.request(id + "-status", 0, 0).content(new Content.Status(state, -1, cfg.node(), detail)), MONITORING,
				OBSERVER, REPORTER);
	}

	/** Bays usable at a given tick (all configured bays after a disruption ends). */
	private int baysAt(int t) {
		return restoreAt >= 0 && t >= restoreAt ? cfg.bays() : bays;
	}

	/** Earliest [start, bay] at or after {@code earliest} with a bay free for the unload duration. */
	private int[] findSlot(int earliest, String exclude) {
		int d = cfg.unloadMinutes();
		for (int s = earliest; s < earliest + 400; s++) {
			for (int bay = 0; bay < cfg.bays(); bay++) {
				boolean usable = true;
				for (int t = s; t < s + d && usable; t++) {
					usable = bay < baysAt(t);
				}
				if (!usable) {
					continue;
				}
				final int b = bay;
				final int st = s;
				boolean clash = reservations.values().stream()
						.filter(r -> !r.id.equals(exclude))
						.filter(r -> r.status == ResStatus.OFFERED || r.status == ResStatus.CONFIRMED
								|| r.status == ResStatus.IN_PROGRESS)
						.anyMatch(r -> r.bay == b && st < r.end && r.start < st + d);
				if (!clash) {
					return new int[] { s, bay };
				}
			}
		}
		return null;
	}

	// ---------------------------------------------------------------------- inspector view

	@Override
	public AgentView view() {
		Map<String, String> obs = new LinkedHashMap<>();
		obs.put("accepts", cfg.accepts().toString());
		obs.put("bays available", bays + " / " + cfg.bays() + (restoreAt >= 0 ? " (restore at " + restoreAt + ")"
				: ""));
		obs.put("received", kg(received) + " of " + kg(cfg.capacityKg()));
		obs.put("capacity committed", kg(committedKg()));
		obs.put("capacity remaining (uncommitted)", kg(Math.max(0, remainingCapacity())));
		obs.put("queue observed", queueSeen.stream().map(QueuedTruck::truckId).toList().toString());
		List<String> commits = new ArrayList<>();
		reservations.values().stream().filter(r -> r.status != ResStatus.DONE && r.status != ResStatus.EXPIRED
				&& r.status != ResStatus.CANCELLED).forEach(r -> commits.add(String.format(Locale.ROOT,
						"%s %s %s bay %d ticks %d-%d %.0f kg %s", r.id, r.status, r.truckId, r.bay, r.start, r.end,
						r.qty, r.type)));
		long done = reservations.values().stream().filter(r -> r.status == ResStatus.DONE).count();
		commits.add(done + " reservation(s) completed");
		String state = "bays " + bays + "/" + cfg.bays() + ", queue " + queueSeen.size();
		return new AgentView(id, ("recycler".equals(role) ? "Recycling facility - " : "Residual facility - ")
				+ cfg.name(), roles(), state, obs, kg(received) + " received", commits, recentDecisions(12),
				recentReceived(12));
	}
}
