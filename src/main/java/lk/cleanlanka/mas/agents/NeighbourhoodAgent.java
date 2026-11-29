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
import lk.cleanlanka.mas.config.ScenarioConfig.Mode;
import lk.cleanlanka.mas.config.ScenarioConfig.NeighbourhoodConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.ProtocolConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.TruckConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.Urgency;
import lk.cleanlanka.mas.model.Load;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.AgentView;
import lk.cleanlanka.mas.sim.CleanLankaOrganization;
import lk.cleanlanka.mas.sim.Perception.NeighbourhoodPerception;
import lk.cleanlanka.mas.sim.Phase;
import lk.cleanlanka.mas.sim.PhysicalEvent;
import lk.cleanlanka.mas.sim.RunContext;
import lk.cleanlanka.mas.sim.WasteEnvironment;
import madkit.kernel.AgentAddress;

import static lk.cleanlanka.mas.sim.CleanLankaOrganization.COLLECTION;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.COLLECTOR;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.REQUESTER;

/**
 * A neighbourhood (group {@code collection}, role {@code requester}). It is the initiator
 * of the collection contract net.
 * <p>
 * <b>Objective:</b> timely service and low overflow. <b>Local knowledge:</b> its own stock
 * (observed), the map, bids/declines and status messages it received.
 * <p>
 * <b>Bid evaluation policy</b> (documented in docs/PROTOCOL.md): lowest score wins, ties by
 * truck id, where {@code score = (etaTick - now) * urgencyWeight + 40 * (1 - coverage) +
 * 4 * queuedCommitments} and {@code coverage = collectable / requested} (capped at 1).
 */
public final class NeighbourhoodAgent extends CleanLankaAgent {

	private final NeighbourhoodConfig cfg;
	private final boolean coordinated;
	private final ProtocolConfig proto;
	private Urgency urgency;
	private Load stock = Load.ZERO;
	private String loadingTruck;
	private int requestSeq;
	private Request current;
	private int cooldownUntil = -1;
	private boolean standingPassesIssued;
	private final List<String> history = new ArrayList<>();
	private final Map<String, Integer> collectionsByTruck = new TreeMap<>();
	private Load collectedTotal = Load.ZERO;
	private String lastObservation = "";

	enum RStatus {
		OPEN, WAIT_RETRY, AWARDING, CONFIRMED, IN_SERVICE
	}

	/** A bid this neighbourhood holds for the current revision. */
	record BidInfo(String truckId, AgentAddress address, Content.Bid bid, int revision, double score) {
	}

	/** A confirmed or pending assignment of the request to a truck. */
	static final class Assignment {
		final String truckId;
		final AgentAddress address;
		final int version;
		int eta;
		String lastState = "CONFIRMED";

		Assignment(String truckId, AgentAddress address, int version, int eta) {
			this.truckId = truckId;
			this.address = address;
			this.version = version;
			this.eta = eta;
		}
	}

	/** Private lifecycle state of the current request. */
	static final class Request {
		final String id;
		final int created;
		int revision;
		RStatus status;
		boolean urgent;
		int bidDeadline;
		int nextRoundAt;
		int retries;
		int windowEnd;
		int awardVersion;
		int acceptDeadline;
		int reallocations;
		boolean reallocRound;
		Load requested = Load.ZERO;
		final Map<String, BidInfo> bids = new TreeMap<>();
		final Map<String, String> declines = new TreeMap<>();
		final List<BidInfo> reserve = new ArrayList<>();
		BidInfo pendingAward;
		Assignment confirmed;

		Request(String id, int created) {
			this.id = id;
			this.created = created;
		}
	}

	public NeighbourhoodAgent(NeighbourhoodConfig cfg, RunContext ctx) {
		super(cfg.id(), ctx);
		this.cfg = cfg;
		this.coordinated = ctx.config().mode() == Mode.COORDINATED;
		this.proto = ctx.protocol();
		this.urgency = cfg.urgency() == null ? Urgency.NORMAL : cfg.urgency();
	}

	@Override
	protected Phase myPhase() {
		return Phase.NEIGHBOURHOODS;
	}

	@Override
	protected void setupRoles() {
		joinRole(COLLECTION, REQUESTER);
	}

	private WasteEnvironment env() {
		return getEnvironment();
	}

	private double threshold() {
		return cfg.requestThresholdFraction() * cfg.storageCapacityKg();
	}

	// ====================================================================== behaviour

	/** Activated by the scheduler once per tick in {@link Phase#NEIGHBOURHOODS}. */
	public void neighbourhoodPhase() {
		NeighbourhoodPerception p = env().perceive(this);
		stock = p.stock();
		loadingTruck = p.loadingTruck();
		lastObservation = String.format(Locale.ROOT, "stock %s, capacity %.0f kg%s", stock, p.capacityKg(),
				loadingTruck == null ? "" : ", " + loadingTruck + " loading here");
		for (PhysicalEvent e : p.events()) {
			observe(e);
		}
		if (!coordinated) {
			fixedPlanStep();
			return;
		}
		for (AclMessage m : takeEligibleMessages()) {
			handle(m);
		}
		decideRequest();
	}

	// ---------------------------------------------------------------------- observations

	private void observe(PhysicalEvent e) {
		switch (e) {
		case PhysicalEvent.UrgentCall u -> onUrgentCall(u);
		case PhysicalEvent.LoadingStarted ls -> {
			if (current != null && ls.requestId().equals(current.id)) {
				current.status = RStatus.IN_SERVICE;
				ctx.recorder().requestServiceStarted(current.id, ls.truckId());
			} else if (!coordinated && current != null) {
				current.status = RStatus.IN_SERVICE;
				ctx.recorder().requestServiceStarted(current.id, ls.truckId());
			}
		}
		case PhysicalEvent.LoadingFinished lf -> {
			collectedTotal = collectedTotal.plus(lf.collected());
			collectionsByTruck.merge(lf.truckId(), 1, Integer::sum);
			history.add(0, String.format(Locale.ROOT, "t%d %s collected %s (%s)%s", lf.tick(), lf.truckId(),
					lf.collected(), lf.reason(), lf.interrupted() ? " INTERRUPTED" : ""));
			if (!coordinated && current != null) {
				boolean partial = lf.leftAtSite().total() >= threshold();
				closeRequest(partial ? "PARTIAL" : "COMPLETED", "fixed-plan visit by " + lf.truckId());
			}
			if (!lf.interrupted()) {
				urgency = cfg.urgency() == null ? Urgency.NORMAL : cfg.urgency();
			}
		}
		default -> {
		}
		}
	}

	private void onUrgentCall(PhysicalEvent.UrgentCall u) {
		urgency = Urgency.URGENT;
		ctx.recorder().event(EventType.URGENCY_RAISED, List.of(id), Map.of("addedKg", u.added().total()),
				id + " urgency raised to URGENT");
		if (current == null) {
			decide("urgent call: open a new urgent request", "no request in progress and " + u.added()
					+ " was added");
			openRequest(true);
			return;
		}
		current.urgent = true;
		ctx.recorder().requestUrgent(current.id);
		if (!coordinated) {
			decide("urgent call noted", "fixed plan: no renegotiation possible");
			return;
		}
		switch (current.status) {
		case CONFIRMED -> considerReallocation("urgent call");
		case IN_SERVICE -> decide("keep current service", current.confirmed.truckId + " is already loading");
		default -> decide("mark request urgent", "next tender round will use URGENT weighting");
		}
	}

	// ---------------------------------------------------------------------- fixed plan mode

	private void fixedPlanStep() {
		if (!standingPassesIssued) {
			for (TruckConfig t : ctx.config().trucks()) {
				if (t.fixedRoute().contains(id)) {
					env().issueCollectionPass(this, "STANDING-" + t.id(), t.id(), 0, true);
				}
			}
			standingPassesIssued = true;
			decide("issue standing loading passes", "fixed plan: trucks visit on a fixed cyclic route");
		}
		for (AclMessage m : takeEligibleMessages()) {
			handled(m, Status.PROCESSED, "fixed plan: neighbourhood does not negotiate");
		}
		if (current == null && (stock.total() >= threshold() || urgency == Urgency.URGENT && stock.total() > 0)) {
			String rid = String.format(Locale.ROOT, "%s-NEED%03d", id, ++requestSeq);
			current = new Request(rid, tick());
			current.status = RStatus.OPEN;
			current.urgent = urgency == Urgency.URGENT;
			ctx.recorder().requestOpened(rid, id, current.urgent);
			ctx.recorder().event(EventType.REQUEST_OPENED, List.of(id), Map.of("request", rid, "mode", "FIXED"),
					id + " service need " + rid + " (waiting for the scheduled truck)");
		}
	}

	// ---------------------------------------------------------------------- coordinated mode

	private void openRequest(boolean urgentCall) {
		String rid = String.format(Locale.ROOT, "%s-R%03d", id, ++requestSeq);
		current = new Request(rid, tick());
		current.urgent = urgentCall || urgency == Urgency.URGENT;
		current.revision = 0;
		ctx.recorder().requestOpened(rid, id, current.urgent);
		ctx.recorder().event(EventType.REQUEST_OPENED, List.of(id),
				Map.of("request", rid, "stockKg", stock.total(), "urgent", current.urgent),
				id + " opened " + rid + " with " + stock);
		if (!coordinated) {
			current.status = RStatus.OPEN;
			return;
		}
		tender(false);
	}

	/** Starts a new tender revision (call for proposals to every collector). */
	private void tender(boolean reallocation) {
		Request r = current;
		r.revision++;
		r.bids.clear();
		r.declines.clear();
		r.reserve.clear();
		r.pendingAward = null;
		r.reallocRound = reallocation;
		r.bidDeadline = tick() + proto.bidWindowTicks();
		r.windowEnd = cfg.serviceWindowEnd();
		r.requested = stock;
		r.status = reallocation ? RStatus.CONFIRMED : RStatus.OPEN;
		Urgency u = r.urgent ? Urgency.URGENT : urgency;
		Content.CollectionRequest c = new Content.CollectionRequest(id, cfg.node(), stock.recyclable(),
				stock.residual(), u, cfg.serviceWindowStart(), r.windowEnd, r.bidDeadline, reallocation,
				r.confirmed == null ? null : r.confirmed.truckId);
		AclMessage.Builder b = message(MessageType.COLLECTION_REQUEST, COLLECTION, REQUESTER)
				.conversationId(r.id).replyWith(r.id + "/rev" + r.revision).replyBy(r.bidDeadline)
				.request(r.id, r.revision, r.awardVersion).content(c);
		broadcastToRole(b, COLLECTION, COLLECTOR, REQUESTER);
		if (r.revision > 1 && !reallocation) {
			ctx.recorder().event(EventType.REQUEST_REOPENED, List.of(id), Map.of("request", r.id, "revision",
					r.revision), id + " re-tendered " + r.id + " (revision " + r.revision + ")");
		}
	}

	private void handle(AclMessage m) {
		Request r = current;
		boolean sameRequest = r != null && r.id.equals(m.requestId());
		switch (m.type()) {
		case BID -> {
			if (!sameRequest || m.revision() != r.revision || !(r.status == RStatus.OPEN || r.reallocRound)) {
				handled(m, Status.STALE, "bid for an old revision or closed tender");
			} else if (m.tick() > r.bidDeadline) {
				handled(m, Status.EXPIRED, "bid after deadline " + r.bidDeadline);
			} else {
				Content.Bid bid = m.contentAs(Content.Bid.class);
				double score = score(bid);
				r.bids.put(bid.truckId(), new BidInfo(bid.truckId(), m.getSender(), bid, r.revision, score));
				handled(m, Status.PROCESSED, String.format(Locale.ROOT, "bid recorded, score %.1f", score));
			}
		}
		case DECLINE -> {
			if (sameRequest && m.revision() == r.revision) {
				r.declines.put(m.senderId(), m.content().summary());
				handled(m, Status.PROCESSED, "decline recorded");
			} else {
				handled(m, Status.STALE, "decline for an old revision");
			}
		}
		case ACCEPT -> onAccept(m);
		case REJECT -> onReject(m);
		case STATUS_UPDATE -> onStatus(m);
		case COMPLETE -> onComplete(m);
		case CANCEL -> onTruckCancel(m);
		case NOT_UNDERSTOOD -> handled(m, Status.PROCESSED, "peer did not understand: " + m.content().summary());
		default -> notUnderstood(m, COLLECTION, REQUESTER, "a requester does not handle " + m.type());
		}
	}

	private double score(Content.Bid bid) {
		double requested = Math.max(1, current.requested.total());
		double coverage = Math.min(1, (bid.collectableRecyclableKg() + bid.collectableResidualKg()) / requested);
		double weight = current.urgent ? Urgency.URGENT.weight : urgency.weight;
		return (bid.etaTick() - tick()) * weight + 40 * (1 - coverage) + 4 * bid.queuedCommitments();
	}

	private void onAccept(AclMessage m) {
		Request r = current;
		BidInfo pa = r == null ? null : r.pendingAward;
		if (pa == null || !r.id.equals(m.requestId()) || !pa.truckId().equals(m.senderId())
				|| m.assignmentVersion() != r.awardVersion) {
			handled(m, Status.STALE, "accept does not match the pending award");
			return;
		}
		if (m.tick() > r.acceptDeadline) {
			handled(m, Status.EXPIRED, "accept after deadline " + r.acceptDeadline);
			return;
		}
		Content.Accept a = m.contentAs(Content.Accept.class);
		Assignment old = r.confirmed;
		if (r.status == RStatus.IN_SERVICE && old != null && !old.truckId.equals(pa.truckId())) {
			// The current truck started loading while the reallocation award was in flight:
			// physical service wins; withdraw the new award explicitly.
			handled(m, Status.PROCESSED, "accept arrived after service started; withdrawing award");
			sendCancel(new Assignment(pa.truckId(), pa.address(), r.awardVersion, -1), "SERVICE_ALREADY_STARTED",
					old.truckId + " is loading");
			r.pendingAward = null;
			r.reallocRound = false;
			rejectOthers(r, old.truckId, "service already started");
			return;
		}
		if (old != null) {
			env().revokeCollectionPass(this, r.id);
			if (!old.truckId.equals(pa.truckId())) {
				sendCancel(old, "REALLOCATED", "reassigned to " + pa.truckId());
				ctx.recorder().event(EventType.ASSIGNMENT_CANCELLED, List.of(id, old.truckId),
						Map.of("request", r.id, "reason", "REALLOCATED"),
						id + " cancelled " + old.truckId + " v" + old.version + " (reallocated to " + pa.truckId()
								+ ")");
			}
		}
		r.confirmed = new Assignment(pa.truckId(), pa.address(), r.awardVersion, a.etaTick());
		r.pendingAward = null;
		r.reallocRound = false;
		r.status = RStatus.CONFIRMED;
		env().issueCollectionPass(this, r.id, pa.truckId(), r.awardVersion, false);
		handled(m, Status.PROCESSED, "assignment confirmed v" + r.awardVersion);
		ctx.recorder().event(EventType.ASSIGNMENT_CONFIRMED, List.of(id, pa.truckId()),
				Map.of("request", r.id, "version", r.awardVersion, "eta", a.etaTick()),
				id + " " + r.id + " confirmed with " + pa.truckId() + " (ETA " + a.etaTick() + ")");
		if (old != null) {
			ctx.recorder().event(EventType.REALLOCATION_RESULT, List.of(id, pa.truckId()),
					Map.of("request", r.id, "from", old.truckId, "to", pa.truckId()),
					id + " reallocation: " + old.truckId + " (ETA " + old.eta + ") -> " + pa.truckId() + " (ETA "
							+ a.etaTick() + ")");
		}
		rejectOthers(r, pa.truckId(), "awarded to " + pa.truckId());
	}

	private void rejectOthers(Request r, String winner, String reason) {
		for (BidInfo bi : r.bids.values()) {
			if (!bi.truckId().equals(winner)) {
				sendTo(message(MessageType.BID_REJECTED, COLLECTION, REQUESTER).conversationId(r.id)
						.request(r.id, bi.revision(), r.awardVersion).content(new Content.BidRejected(reason, winner)),
						bi.address(), REQUESTER);
			}
		}
		r.bids.clear();
		r.reserve.clear();
	}

	private void onReject(AclMessage m) {
		Request r = current;
		BidInfo pa = r == null ? null : r.pendingAward;
		if (pa == null || !r.id.equals(m.requestId()) || !pa.truckId().equals(m.senderId())
				|| m.assignmentVersion() != r.awardVersion) {
			handled(m, Status.STALE, "reject does not match the pending award");
			return;
		}
		handled(m, Status.PROCESSED, "award rejected: " + m.content().summary());
		decide("award to " + pa.truckId() + " failed", "truck re-checked feasibility and refused: "
				+ m.content().summary());
		awardNextOrRetry();
	}

	private void onStatus(AclMessage m) {
		Request r = current;
		Content.Status s = m.contentAs(Content.Status.class);
		if (r == null || r.confirmed == null || !r.id.equals(m.requestId())
				|| !r.confirmed.truckId.equals(m.senderId())) {
			handled(m, Status.PROCESSED, "status noted (no matching active assignment)");
			return;
		}
		if (m.assignmentVersion() != r.confirmed.version) {
			handled(m, Status.STALE, "status for an older assignment version");
			return;
		}
		r.confirmed.lastState = s.state();
		if (s.etaTick() >= 0) {
			r.confirmed.eta = s.etaTick();
		}
		handled(m, Status.PROCESSED, "assignment status " + s.state());
		if (r.status == RStatus.CONFIRMED && !r.reallocRound && r.pendingAward == null
				&& ("ETA_REVISED".equals(s.state()) || "EN_ROUTE".equals(s.state()))
				&& r.confirmed.eta > r.windowEnd) {
			considerReallocation("revised ETA " + r.confirmed.eta + " is after window end " + r.windowEnd);
		}
	}

	private void onComplete(AclMessage m) {
		Request r = current;
		Content.Complete c = m.contentAs(Content.Complete.class);
		if (r == null || r.confirmed == null || !r.id.equals(m.requestId())
				|| !r.confirmed.truckId.equals(m.senderId())) {
			handled(m, Status.PROCESSED, "completion of a superseded assignment: waste was physically collected");
			return;
		}
		handled(m, Status.PROCESSED, "collection complete");
		double left = c.leftRecyclableKg() + c.leftResidualKg();
		boolean partial = c.partial() || left >= threshold();
		closeRequest(partial ? "PARTIAL" : "COMPLETED", c.summary());
	}

	private void onTruckCancel(AclMessage m) {
		Request r = current;
		Content.Cancel c = m.contentAs(Content.Cancel.class);
		boolean matchesConfirmed = r != null && r.confirmed != null && r.id.equals(m.requestId())
				&& r.confirmed.truckId.equals(m.senderId()) && r.confirmed.version == m.assignmentVersion();
		boolean matchesPending = r != null && r.pendingAward != null && r.id.equals(m.requestId())
				&& r.pendingAward.truckId().equals(m.senderId());
		if (!matchesConfirmed && !matchesPending) {
			handled(m, Status.STALE, "cancel for an assignment that is no longer active");
			return;
		}
		handled(m, Status.PROCESSED, "truck cancelled: " + c.reason());
		ctx.recorder().event(EventType.ASSIGNMENT_CANCELLED, List.of(id, m.senderId()),
				Map.of("request", r.id, "reason", c.reason(), "collectedBeforeCancelKg",
						c.collectedRecyclableKg() + c.collectedResidualKg()),
				id + ": " + m.senderId() + " cancelled " + r.id + " (" + c.reason() + ")");
		if (matchesPending) {
			awardNextOrRetry();
			return;
		}
		env().revokeCollectionPass(this, r.id);
		r.confirmed = null;
		if (r.status == RStatus.IN_SERVICE) {
			closeRequest("PARTIAL", "service interrupted: " + c.reason());
			if (stock.total() >= proto.minUsefulCollectKg()) {
				decide("open a new request for the uncollected remainder", "remaining " + stock
						+ " still needs collection after the interruption");
				openRequest(urgency == Urgency.URGENT);
			}
		} else {
			decide("re-tender " + r.id, "assigned truck " + m.senderId() + " withdrew (" + c.reason() + ")");
			r.retries = 0;
			tender(false);
		}
	}

	private void sendCancel(Assignment a, String reason, String detail) {
		sendTo(message(MessageType.CANCEL, Performative.CANCEL, COLLECTION, REQUESTER).conversationId(current.id)
				.request(current.id, current.revision, a.version).content(new Content.Cancel(reason, 0, 0, detail)),
				a.address, REQUESTER);
	}

	private void considerReallocation(String why) {
		Request r = current;
		if (r.reallocations >= proto.maxReallocations()) {
			decide("keep " + r.confirmed.truckId, why + ", but the reallocation limit ("
					+ proto.maxReallocations() + ") is reached");
			return;
		}
		int deadline = r.urgent ? tick() + proto.urgentMaxWaitMinutes() : r.windowEnd;
		if (r.confirmed.eta <= deadline && r.confirmed.eta <= r.windowEnd) {
			decide("keep " + r.confirmed.truckId, why + ", but its ETA " + r.confirmed.eta + " meets deadline "
					+ deadline);
			return;
		}
		r.reallocations++;
		decide("start reallocation round for " + r.id, why + "; current ETA " + r.confirmed.eta
				+ " misses deadline " + deadline);
		ctx.recorder().event(EventType.REALLOCATION_STARTED, List.of(id, r.confirmed.truckId),
				Map.of("request", r.id, "currentEta", r.confirmed.eta, "deadline", deadline),
				id + " asks for better offers than " + r.confirmed.truckId + " (ETA " + r.confirmed.eta + ")");
		tender(true);
	}

	private void decideRequest() {
		int now = tick();
		Request r = current;
		if (r == null) {
			boolean inWindow = now >= cfg.serviceWindowStart() && now < cfg.serviceWindowEnd();
			boolean needs = stock.total() >= threshold()
					|| (urgency == Urgency.URGENT && stock.total() >= proto.minUsefulCollectKg());
			if (inWindow && needs && now >= cooldownUntil) {
				decide("open collection request", String.format(Locale.ROOT, "stock %.0f kg >= threshold %.0f kg%s",
						stock.total(), threshold(), urgency == Urgency.URGENT ? " (URGENT)" : ""));
				openRequest(false);
			}
			return;
		}
		if (now >= r.windowEnd && (r.status == RStatus.OPEN || r.status == RStatus.WAIT_RETRY
				|| r.status == RStatus.AWARDING)) {
			markUnserved("service window closed at " + r.windowEnd);
			return;
		}
		if (r.pendingAward != null && now > r.acceptDeadline) {
			BidInfo pa = r.pendingAward;
			decide("award to " + pa.truckId() + " timed out", "no ACCEPT by tick " + r.acceptDeadline
					+ "; sending CANCEL so a late acceptance cannot create a ghost commitment");
			sendCancel(new Assignment(pa.truckId(), pa.address(), r.awardVersion, -1), "ACCEPT_TIMEOUT", null);
			awardNextOrRetry();
			return;
		}
		switch (r.status) {
		case OPEN -> {
			if (now >= r.bidDeadline) {
				evaluateBids();
			}
		}
		case WAIT_RETRY -> {
			if (now >= r.nextRoundAt) {
				r.urgent = r.urgent || urgency == Urgency.URGENT;
				tender(false);
			}
		}
		case AWARDING -> {
			// waiting for ACCEPT/REJECT; timeout handled above
		}
		case CONFIRMED -> {
			if (r.reallocRound && now >= r.bidDeadline && r.pendingAward == null) {
				evaluateReallocation();
			}
		}
		case IN_SERVICE -> {
		}
		}
	}

	private List<BidInfo> rankedValidBids() {
		int now = tick();
		List<BidInfo> l = new ArrayList<>(current.bids.values());
		l.removeIf(b -> b.bid().validUntil() < now);
		l.sort(Comparator.comparingDouble(BidInfo::score).thenComparing(BidInfo::truckId));
		return l;
	}

	private void evaluateBids() {
		Request r = current;
		List<BidInfo> ranked = rankedValidBids();
		if (ranked.isEmpty()) {
			r.retries++;
			String why = r.declines.isEmpty() ? "no answers" : "declines: " + r.declines;
			if (r.retries > proto.maxRetries()) {
				markUnserved("no feasible bid after " + proto.maxRetries() + " retries (" + why + ")");
			} else {
				r.status = RStatus.WAIT_RETRY;
				r.nextRoundAt = tick() + proto.retryBackoffTicks();
				decide("retry tender later", "no bids for revision " + r.revision + " (" + why + "); retry "
						+ r.retries + "/" + proto.maxRetries() + " at tick " + r.nextRoundAt);
			}
			return;
		}
		r.reserve.clear();
		r.reserve.addAll(ranked);
		award(r.reserve.remove(0), ranked);
	}

	private void award(BidInfo best, List<BidInfo> ranked) {
		Request r = current;
		r.awardVersion++;
		r.pendingAward = best;
		r.acceptDeadline = tick() + proto.acceptWindowTicks();
		if (r.confirmed == null) {
			r.status = RStatus.AWARDING; // during reallocation the status stays CONFIRMED/IN_SERVICE
		}
		StringBuilder why = new StringBuilder(String.format(Locale.ROOT, "lowest score %.1f (ETA %d", best.score(),
				best.bid().etaTick()));
		why.append(String.format(Locale.ROOT, ", covers %.0f kg)", best.bid().collectableRecyclableKg()
				+ best.bid().collectableResidualKg()));
		if (ranked.size() > 1) {
			why.append(" among ").append(ranked.size()).append(" bids: ");
			ranked.forEach(b -> why.append(String.format(Locale.ROOT, "%s=%.1f ", b.truckId(), b.score())));
		}
		decide("award " + r.id + " to " + best.truckId(), why.toString().trim());
		sendTo(message(MessageType.AWARD, COLLECTION, REQUESTER).conversationId(r.id)
				.replyWith(r.id + "/award" + r.awardVersion).replyBy(r.acceptDeadline)
				.request(r.id, r.revision, r.awardVersion)
				.content(new Content.Award(best.truckId(), best.bid().etaTick(), r.acceptDeadline, best.score())),
				best.address(), REQUESTER);
	}

	private void awardNextOrRetry() {
		Request r = current;
		r.pendingAward = null;
		int now = tick();
		r.reserve.removeIf(b -> b.bid().validUntil() < now);
		if (!r.reserve.isEmpty()) {
			award(r.reserve.remove(0), List.of());
			return;
		}
		if (r.confirmed != null) {
			r.status = RStatus.CONFIRMED;
			r.reallocRound = false;
			decide("keep " + r.confirmed.truckId, "no alternative truck confirmed");
			return;
		}
		r.retries++;
		if (r.retries > proto.maxRetries()) {
			markUnserved("no truck confirmed after " + proto.maxRetries() + " retries");
		} else {
			r.status = RStatus.WAIT_RETRY;
			r.nextRoundAt = now + proto.retryBackoffTicks();
		}
	}

	private void evaluateReallocation() {
		Request r = current;
		List<BidInfo> ranked = rankedValidBids();
		Assignment cur = r.confirmed;
		BidInfo best = ranked.isEmpty() ? null : ranked.get(0);
		if (best == null) {
			r.reallocRound = false;
			decide("keep " + cur.truckId, "reallocation round received no bids");
			ctx.recorder().event(EventType.REALLOCATION_RESULT, List.of(id, cur.truckId),
					Map.of("request", r.id, "result", "kept"), id + " kept " + cur.truckId + " (no bids)");
			return;
		}
		boolean sameTruck = best.truckId().equals(cur.truckId);
		boolean gain = best.bid().etaTick() + proto.reallocationMinGainMinutes() <= cur.eta;
		if ((sameTruck && best.bid().etaTick() < cur.eta) || (!sameTruck && gain)) {
			r.reserve.clear();
			for (BidInfo b : ranked) {
				if (b != best && (b.truckId().equals(cur.truckId)
						|| b.bid().etaTick() + proto.reallocationMinGainMinutes() <= cur.eta)) {
					r.reserve.add(b);
				}
			}
			award(best, ranked);
		} else {
			r.reallocRound = false;
			decide("keep " + cur.truckId, String.format(Locale.ROOT,
					"best alternative %s ETA %d does not beat current ETA %d by %d min", best.truckId(),
					best.bid().etaTick(), cur.eta, proto.reallocationMinGainMinutes()));
			ctx.recorder().event(EventType.REALLOCATION_RESULT, List.of(id, cur.truckId),
					Map.of("request", r.id, "result", "kept"), id + " kept " + cur.truckId);
			rejectOthers(r, cur.truckId, "current assignment kept");
		}
	}

	private void markUnserved(String reason) {
		Request r = current;
		if (r.pendingAward != null) {
			BidInfo pa = r.pendingAward;
			sendCancel(new Assignment(pa.truckId(), pa.address(), r.awardVersion, -1), "REQUEST_UNSERVED", reason);
		}
		decide("mark " + r.id + " UNSERVED", reason);
		ctx.recorder().event(EventType.REQUEST_UNSERVED, List.of(id), Map.of("request", r.id, "reason", reason),
				id + " " + r.id + " unserved: " + reason);
		ctx.recorder().requestClosed(r.id, "UNSERVED");
		history.add(0, "t" + tick() + " " + r.id + " UNSERVED: " + reason);
		current = null;
		cooldownUntil = tick() + proto.unservedCooldownTicks();
	}

	private void closeRequest(String status, String detail) {
		Request r = current;
		if (coordinated && r.pendingAward != null) {
			BidInfo pa = r.pendingAward;
			sendCancel(new Assignment(pa.truckId(), pa.address(), r.awardVersion, -1), "REQUEST_CLOSED", status);
			r.pendingAward = null;
		}
		ctx.recorder().requestClosed(r.id, status);
		ctx.recorder().event("PARTIAL".equals(status) ? EventType.REQUEST_PARTIAL : EventType.REQUEST_COMPLETED,
				List.of(id), Map.of("request", r.id), id + " " + r.id + " " + status + ": " + detail);
		history.add(0, "t" + tick() + " " + r.id + " " + status);
		current = null;
	}

	// ---------------------------------------------------------------------- inspector view

	@Override
	public AgentView view() {
		Map<String, String> obs = new LinkedHashMap<>();
		obs.put("stock", stock.toString());
		obs.put("threshold", kg(threshold()));
		obs.put("urgency", urgency.name());
		obs.put("service window", cfg.serviceWindowStart() + "-" + cfg.serviceWindowEnd());
		obs.put("observed", lastObservation);
		obs.put("collected so far", collectedTotal.toString());
		obs.put("collections by truck", collectionsByTruck.toString());
		List<String> commits = new ArrayList<>();
		String state = "idle";
		if (current != null) {
			Request r = current;
			state = r.status + " " + r.id + " rev" + r.revision;
			commits.add(r.id + " status " + r.status + (r.urgent ? " URGENT" : "") + ", opened t" + r.created
					+ ", retries " + r.retries);
			if (r.confirmed != null) {
				commits.add("assigned to " + r.confirmed.truckId + " v" + r.confirmed.version + ", ETA "
						+ r.confirmed.eta + ", last state " + r.confirmed.lastState);
				state = r.status + " " + r.id + " -> " + r.confirmed.truckId;
			}
			if (r.pendingAward != null) {
				commits.add("awaiting ACCEPT from " + r.pendingAward.truckId() + " until t" + r.acceptDeadline);
			}
			r.bids.values().forEach(b -> commits.add(String.format(Locale.ROOT, "bid %s: %s score %.1f",
					b.truckId(), b.bid().summary(), b.score())));
			r.declines.forEach((k, v) -> commits.add("decline " + k + ": " + v));
		} else if (cooldownUntil > tick()) {
			state = "cooldown until t" + cooldownUntil;
		}
		commits.addAll(history.stream().limit(8).toList());
		return new AgentView(id, "Neighbourhood - " + cfg.name(), roles(), state, obs, stock.toString(), commits,
				recentDecisions(12), recentReceived(12));
	}

	public String requestStateLabel() {
		return current == null ? "none" : current.status.name();
	}
}
