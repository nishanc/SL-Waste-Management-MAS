package lk.cleanlanka.mas.sim;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import lk.cleanlanka.mas.agents.FacilityAgent;
import lk.cleanlanka.mas.agents.NeighbourhoodAgent;
import lk.cleanlanka.mas.agents.TruckAgent;
import lk.cleanlanka.mas.config.ScenarioConfig.DisruptionConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.FacilityConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.NeighbourhoodConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.TruckConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.Urgency;
import lk.cleanlanka.mas.model.Load;
import lk.cleanlanka.mas.model.RoadNetwork;
import lk.cleanlanka.mas.model.WasteType;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.FacilitySnap;
import lk.cleanlanka.mas.record.Snapshots.LedgerSnap;
import lk.cleanlanka.mas.record.Snapshots.NeighbourhoodSnap;
import lk.cleanlanka.mas.record.Snapshots.TruckSnap;
import lk.cleanlanka.mas.sim.Perception.FacilityPerception;
import lk.cleanlanka.mas.sim.Perception.NeighbourhoodPerception;
import lk.cleanlanka.mas.sim.Perception.QueuedTruck;
import lk.cleanlanka.mas.sim.Perception.TruckPerception;
import lk.cleanlanka.mas.sim.Perception.TruckStatus;
import madkit.simulation.SimuEnvironment;

/**
 * Authoritative physical world of the simulation (a MaDKit {@link SimuEnvironment}).
 * <p>
 * It owns positions, waste stocks, truck loads, facility bays and receipts, validates every
 * physical action and maintains the mass-balance ledger. It does <em>not</em> decide who
 * collects what: agents decide through ACL negotiation, and grant physical permissions
 * through "gate passes" (a neighbourhood authorises a confirmed truck to load; a facility
 * authorises a confirmed reservation to unload). The environment checks those passes, which
 * prevents duplicate collection and stops stale messages from reactivating cancelled work.
 * <p>
 * Agents only obtain their own perception ({@link #perceive(TruckAgent)} etc.).
 */
public final class WasteEnvironment extends SimuEnvironment {

	private static final double EPS = 1e-6;
	public static final double MASS_TOLERANCE_KG = 1e-3;

	private final RunContext ctx;
	private final Map<String, TruckBody> trucks = new TreeMap<>();
	private final Map<String, Site> sites = new TreeMap<>();
	private final Map<String, Facility> facilities = new TreeMap<>();
	private final Map<String, TruckAction> pending = new TreeMap<>();
	private final Map<String, List<PhysicalEvent>> inbox = new HashMap<>();
	private final ConcurrentLinkedQueue<UserCommand> commands = new ConcurrentLinkedQueue<>();
	private final Load initial;
	private Load generated = Load.ZERO;
	private Load added = Load.ZERO;
	private Load collected = Load.ZERO;
	private int massViolations;
	private double lastMassError;

	// ------------------------------------------------------------------ physical state

	static final class TruckBody {
		final TruckConfig cfg;
		TruckStatus status;
		String node;
		String edgeFrom;
		String edgeTo;
		double edgeKm;
		double edgeProgress;
		final Deque<String> path = new ArrayDeque<>();
		String destination;
		Load load = Load.ZERO;
		double odometer;
		int busy;
		int brokenUntil = -1;
		boolean active;
		LoadingSession loading;
		UnloadingSession unloading;
		String queuedAt;

		TruckBody(TruckConfig cfg) {
			this.cfg = cfg;
			this.node = cfg.startNode();
			this.status = cfg.availableFromTick() <= 0 ? TruckStatus.IDLE : TruckStatus.UNAVAILABLE;
		}
	}

	static final class LoadingSession {
		final String site;
		final String requestId;
		final int startTick;
		int setupRemaining;
		Load collected = Load.ZERO;

		LoadingSession(String site, String requestId, int setup, int startTick) {
			this.site = site;
			this.requestId = requestId;
			this.setupRemaining = setup;
			this.startTick = startTick;
		}
	}

	static final class UnloadingSession {
		final String facility;
		final String reservationId;
		final WasteType type;
		final double qty;
		final int startTick;
		int remaining;

		UnloadingSession(String facility, String reservationId, WasteType type, double qty, int minutes, int start) {
			this.facility = facility;
			this.reservationId = reservationId;
			this.type = type;
			this.qty = qty;
			this.remaining = minutes;
			this.startTick = start;
		}
	}

	static final class CollectionPass {
		final String requestId;
		final String truckId;
		final int version;
		final boolean standing;
		boolean used;

		CollectionPass(String requestId, String truckId, int version, boolean standing) {
			this.requestId = requestId;
			this.truckId = truckId;
			this.version = version;
			this.standing = standing;
		}
	}

	static final class Site {
		final NeighbourhoodConfig cfg;
		Load stock;
		String loadingTruck;
		Urgency urgency;
		final Map<String, CollectionPass> passes = new TreeMap<>();

		Site(NeighbourhoodConfig cfg) {
			this.cfg = cfg;
			this.stock = new Load(cfg.initialRecyclableKg(), cfg.initialResidualKg());
			this.urgency = cfg.urgency() == null ? Urgency.NORMAL : cfg.urgency();
		}
	}

	static final class UnloadPass {
		final String reservationId;
		final String truckId;
		final WasteType type;
		final double qty;
		final int startTick;
		boolean used;
		boolean revoked;

		UnloadPass(String reservationId, String truckId, WasteType type, double qty, int startTick) {
			this.reservationId = reservationId;
			this.truckId = truckId;
			this.type = type;
			this.qty = qty;
			this.startTick = startTick;
		}
	}

	static final class Facility {
		final FacilityConfig cfg;
		Load received = Load.ZERO;
		int bays;
		int restoreAt = -1;
		final List<QueuedTruck> queue = new ArrayList<>();
		final Map<String, UnloadingSession> unloading = new TreeMap<>();
		final Map<String, UnloadPass> passes = new TreeMap<>();

		Facility(FacilityConfig cfg) {
			this.cfg = cfg;
			this.bays = cfg.bays();
		}
	}

	public WasteEnvironment(RunContext ctx) {
		this.ctx = ctx;
		for (TruckConfig t : ctx.config().trucks()) {
			trucks.put(t.id(), new TruckBody(t));
		}
		Load init = Load.ZERO;
		for (NeighbourhoodConfig n : ctx.config().neighbourhoods()) {
			Site s = new Site(n);
			sites.put(n.id(), s);
			init = init.plus(s.stock);
		}
		for (FacilityConfig f : ctx.config().facilities()) {
			facilities.put(f.id(), new Facility(f));
		}
		this.initial = init;
	}

	@Override
	protected void onActivation() {
		super.onActivation(); // MaDKit: registers as the simulation environment (ENV role)
	}

	private void notify(String agentId, PhysicalEvent e) {
		inbox.computeIfAbsent(agentId, k -> new ArrayList<>()).add(e);
	}

	private List<PhysicalEvent> drain(String agentId) {
		List<PhysicalEvent> l = inbox.remove(agentId);
		return l == null ? List.of() : List.copyOf(l);
	}

	private EventRecorder rec() {
		return ctx.recorder();
	}

	private int now() {
		return ctx.tick();
	}

	// ------------------------------------------------------------------ commands (any thread)

	/** Queues a command; it is applied at the start of the next tick. Thread-safe. */
	public void enqueue(UserCommand c) {
		commands.add(c);
	}

	// ------------------------------------------------------------------ phase: ENV_BEGIN

	/** Activated first in every tick. */
	public void beginTick() {
		int t = now();
		for (DisruptionConfig d : ctx.config().disruptions()) {
			if (d.tick() == t) {
				apply(switch (d.type()) {
				case BREAKDOWN -> new UserCommand.Breakdown(d.target(), d.repairMinutes(), "scenario");
				case URGENT_REQUEST -> new UserCommand.UrgentRequest(d.target(), d.recyclableKg(), d.residualKg(),
						"scenario");
				case FACILITY_BAYS -> new UserCommand.FacilityBays(d.target(), d.bays(), d.durationMinutes(),
						"scenario");
				});
			}
		}
		UserCommand c;
		while ((c = commands.poll()) != null) {
			apply(c);
		}
		for (TruckBody b : trucks.values()) {
			if (b.status == TruckStatus.BROKEN && t >= b.brokenUntil) {
				b.brokenUntil = -1;
				b.status = t >= b.cfg.availableFromTick() ? TruckStatus.IDLE : TruckStatus.UNAVAILABLE;
				notify(b.cfg.id(), new PhysicalEvent.Repaired(t));
				rec().event(EventType.TRUCK_REPAIRED, List.of(b.cfg.id()), Map.of("loadOnBoardKg", b.load.total()),
						b.cfg.id() + " repaired, resumes with " + b.load);
			}
			if (b.status == TruckStatus.UNAVAILABLE && t >= b.cfg.availableFromTick()) {
				b.status = TruckStatus.IDLE;
				notify(b.cfg.id(), new PhysicalEvent.BecameAvailable(t));
				rec().event(EventType.TRUCK_AVAILABLE, List.of(b.cfg.id()), null, b.cfg.id() + " available at "
						+ b.node);
			}
		}
		for (Facility f : facilities.values()) {
			if (f.restoreAt >= 0 && t >= f.restoreAt) {
				f.bays = f.cfg.bays();
				f.restoreAt = -1;
				notify(f.cfg.id(), new PhysicalEvent.BaysChanged(t, f.bays, -1));
				rec().event(EventType.FACILITY_BAYS_CHANGED, List.of(f.cfg.id()), Map.of("bays", f.bays),
						f.cfg.id() + " bays restored to " + f.bays);
			}
		}
		Map<String, Object> gen = new TreeMap<>();
		for (Site s : sites.values()) {
			Load g = ctx.workload().at(s.cfg.id(), t);
			s.stock = s.stock.plus(g);
			generated = generated.plus(g);
			gen.put(s.cfg.id(), List.of(g.recyclable(), g.residual()));
		}
		rec().event(EventType.WASTE_GENERATED, List.copyOf(sites.keySet()), gen, "external waste generation");
	}

	private void apply(UserCommand c) {
		int t = now();
		String reject = switch (c) {
		case UserCommand.Breakdown b -> breakdown(b);
		case UserCommand.RepairNow r -> {
			TruckBody b = trucks.get(r.truckId());
			if (b == null) {
				yield "unknown truck";
			}
			if (b.status != TruckStatus.BROKEN) {
				yield "truck is not broken";
			}
			b.brokenUntil = t;
			yield null;
		}
		case UserCommand.UrgentRequest u -> {
			Site s = sites.get(u.neighbourhoodId());
			if (s == null) {
				yield "unknown neighbourhood";
			}
			if (u.recyclableKg() < 0 || u.residualKg() < 0) {
				yield "negative quantity";
			}
			Load a = new Load(u.recyclableKg(), u.residualKg());
			s.stock = s.stock.plus(a);
			added = added.plus(a);
			s.urgency = Urgency.URGENT;
			notify(s.cfg.id(), new PhysicalEvent.UrgentCall(t, a, c.origin()));
			rec().event(EventType.URGENT_WASTE_ADDED, List.of(s.cfg.id()),
					Map.of("recyclableKg", a.recyclable(), "residualKg", a.residual(), "origin", c.origin()),
					c.describe());
			yield null;
		}
		case UserCommand.FacilityBays fb -> {
			Facility f = facilities.get(fb.facilityId());
			if (f == null) {
				yield "unknown facility";
			}
			if (fb.bays() < 0 || fb.bays() > f.cfg.bays() || fb.durationMinutes() <= 0) {
				yield "bays must be 0.." + f.cfg.bays() + " and duration > 0";
			}
			f.bays = fb.bays();
			f.restoreAt = t + fb.durationMinutes();
			notify(f.cfg.id(), new PhysicalEvent.BaysChanged(t, f.bays, f.restoreAt));
			rec().event(EventType.FACILITY_BAYS_CHANGED, List.of(f.cfg.id()),
					Map.of("bays", f.bays, "restoreAt", f.restoreAt, "origin", c.origin()), c.describe());
			yield null;
		}
		};
		if (reject == null) {
			rec().event(EventType.COMMAND_APPLIED, List.of(), Map.of("origin", c.origin()), c.describe());
		} else {
			rec().event(EventType.COMMAND_REJECTED, List.of(), Map.of("origin", c.origin(), "reason", reject),
					c.describe() + " rejected: " + reject);
		}
	}

	private String breakdown(UserCommand.Breakdown cmd) {
		TruckBody b = trucks.get(cmd.truckId());
		if (b == null) {
			return "unknown truck";
		}
		if (b.status == TruckStatus.BROKEN) {
			return "truck already broken";
		}
		int t = now();
		String during = b.status.name();
		switch (b.status) {
		case LOADING -> finishLoading(b, "BREAKDOWN", true);
		case QUEUED -> {
			Facility f = facilities.get(b.queuedAt);
			QueuedTruck q = f.queue.stream().filter(x -> x.truckId().equals(b.cfg.id())).findFirst().orElse(null);
			f.queue.removeIf(x -> x.truckId().equals(b.cfg.id()));
			String res = q == null ? "?" : q.reservationId();
			notify(b.cfg.id(), new PhysicalEvent.QueueLeft(t, f.cfg.id(), res, b.cfg.id(), "BREAKDOWN"));
			notify(f.cfg.id(), new PhysicalEvent.QueueLeft(t, f.cfg.id(), res, b.cfg.id(), "BREAKDOWN"));
			rec().event(EventType.QUEUE_LEFT, List.of(b.cfg.id(), f.cfg.id()), Map.of("reason", "BREAKDOWN"),
					b.cfg.id() + " left the queue at " + f.cfg.id() + " (breakdown)");
			b.queuedAt = null;
		}
		case UNLOADING -> {
			UnloadingSession u = b.unloading;
			Facility f = facilities.get(u.facility);
			f.unloading.remove(b.cfg.id());
			b.unloading = null;
			notify(b.cfg.id(), new PhysicalEvent.UnloadingAborted(t, f.cfg.id(), u.reservationId, b.cfg.id(),
					"BREAKDOWN"));
			notify(f.cfg.id(), new PhysicalEvent.UnloadingAborted(t, f.cfg.id(), u.reservationId, b.cfg.id(),
					"BREAKDOWN"));
			rec().event(EventType.UNLOADING_ABORTED, List.of(b.cfg.id(), f.cfg.id()),
					Map.of("reservation", u.reservationId, "keptOnTruckKg", u.qty),
					b.cfg.id() + " unloading aborted by breakdown; waste stays on the truck");
		}
		default -> {
			// MOVING / IDLE / UNAVAILABLE: simply stop where it is
		}
		}
		b.path.clear();
		b.destination = null;
		b.status = TruckStatus.BROKEN;
		b.brokenUntil = t + Math.max(1, cmd.repairMinutes());
		notify(b.cfg.id(), new PhysicalEvent.BrokeDown(t, b.brokenUntil, during));
		rec().event(EventType.TRUCK_BROKEN_DOWN, List.of(b.cfg.id()),
				Map.of("during", during, "repairAt", b.brokenUntil, "loadOnBoardKg", b.load.total(), "origin",
						cmd.origin()),
				b.cfg.id() + " broke down while " + during + "; " + b.load + " stays on board; repair at tick "
						+ b.brokenUntil);
		return null;
	}

	// ------------------------------------------------------------------ perception (own state only)

	public TruckPerception perceive(TruckAgent self) {
		TruckBody b = trucks.get(self.id());
		String next = b.node != null ? b.node : b.edgeTo;
		double km = b.node != null ? 0 : b.edgeKm - b.edgeProgress;
		return new TruckPerception(now(), b.status, b.node, next, km, b.destination, b.load,
				b.unloading == null ? 0 : b.unloading.remaining, b.odometer, b.brokenUntil, drain(self.id()));
	}

	public NeighbourhoodPerception perceive(NeighbourhoodAgent self) {
		Site s = sites.get(self.id());
		return new NeighbourhoodPerception(now(), s.stock, s.cfg.storageCapacityKg(), s.loadingTruck,
				drain(self.id()));
	}

	public FacilityPerception perceive(FacilityAgent self) {
		Facility f = facilities.get(self.id());
		List<String> unl = f.unloading.values().stream().map(u -> u.reservationId).toList();
		return new FacilityPerception(now(), f.bays, f.cfg.bays(), f.restoreAt, unl, List.copyOf(f.queue),
				f.received.total(), f.cfg.capacityKg(), drain(self.id()));
	}

	// ------------------------------------------------------------------ actions and passes

	/** A truck's physical intent for this tick (executed in {@link Phase#PHYSICS}). */
	public void submit(TruckAgent self, TruckAction action) {
		pending.put(self.id(), action);
	}

	/** Neighbourhood authorises {@code truckId} to load for {@code requestId}. */
	public void issueCollectionPass(NeighbourhoodAgent self, String requestId, String truckId, int version,
			boolean standing) {
		Site s = sites.get(self.id());
		s.passes.put(requestId, new CollectionPass(requestId, truckId, version, standing));
		rec().event(EventType.PASS_ISSUED, List.of(self.id(), truckId),
				Map.of("request", requestId, "version", version, "standing", standing),
				self.id() + " issued loading pass " + requestId + " v" + version + " to " + truckId);
	}

	/** Revokes a collection pass. Returns false if loading under it has already begun. */
	public boolean revokeCollectionPass(NeighbourhoodAgent self, String requestId) {
		Site s = sites.get(self.id());
		CollectionPass p = s.passes.get(requestId);
		if (p == null) {
			return true;
		}
		if (p.used) {
			return false;
		}
		s.passes.remove(requestId);
		rec().event(EventType.PASS_REVOKED, List.of(self.id(), p.truckId), Map.of("request", requestId),
				self.id() + " revoked loading pass " + requestId + " of " + p.truckId);
		return true;
	}

	/** Facility authorises a confirmed reservation to unload. */
	public void issueUnloadPass(FacilityAgent self, String reservationId, String truckId, WasteType type, double qty,
			int startTick) {
		Facility f = facilities.get(self.id());
		f.passes.put(reservationId, new UnloadPass(reservationId, truckId, type, qty, startTick));
		rec().event(EventType.PASS_ISSUED, List.of(self.id(), truckId),
				Map.of("reservation", reservationId, "qty", qty, "start", startTick),
				self.id() + " issued unloading pass " + reservationId + " to " + truckId);
	}

	/** Revokes an unloading pass; false if unloading under it already started. */
	public boolean revokeUnloadPass(FacilityAgent self, String reservationId) {
		Facility f = facilities.get(self.id());
		UnloadPass p = f.passes.get(reservationId);
		if (p == null) {
			return true;
		}
		if (p.used) {
			return false;
		}
		p.revoked = true;
		rec().event(EventType.PASS_REVOKED, List.of(self.id(), p.truckId), Map.of("reservation", reservationId),
				self.id() + " revoked unloading pass " + reservationId);
		return true;
	}

	// ------------------------------------------------------------------ phase: PHYSICS

	/** Executes submitted actions, facility admissions, travel, loading and unloading. */
	public void physicsPhase() {
		for (TruckBody b : trucks.values()) {
			b.active = false;
		}
		for (Map.Entry<String, TruckAction> e : pending.entrySet()) {
			execute(trucks.get(e.getKey()), e.getValue());
		}
		pending.clear();
		for (Facility f : facilities.values()) {
			admit(f);
		}
		for (TruckBody b : trucks.values()) {
			switch (b.status) {
			case MOVING -> move(b);
			case LOADING -> loadStep(b);
			case UNLOADING -> unloadStep(b);
			default -> {
			}
			}
			if (b.active) {
				b.busy++;
			}
		}
	}

	private void reject(TruckBody b, TruckAction a, String reason) {
		notify(b.cfg.id(), new PhysicalEvent.ActionRejected(now(), a.toString(), reason));
		rec().event(EventType.ACTION_REJECTED, List.of(b.cfg.id()), Map.of("action", a.toString(), "reason", reason),
				b.cfg.id() + " action rejected: " + a + " (" + reason + ")");
	}

	private void execute(TruckBody b, TruckAction a) {
		if (b.status == TruckStatus.BROKEN || b.status == TruckStatus.UNAVAILABLE) {
			reject(b, a, "TRUCK_NOT_OPERATIONAL");
			return;
		}
		RoadNetwork net = ctx.network();
		switch (a) {
		case TruckAction.MoveTo mv -> {
			if (b.status != TruckStatus.IDLE && b.status != TruckStatus.MOVING) {
				reject(b, a, "BUSY_" + b.status);
				return;
			}
			if (!net.hasNode(mv.node())) {
				reject(b, a, "UNKNOWN_NODE");
				return;
			}
			if (mv.node().equals(b.node)) {
				return; // already there
			}
			String from = b.node != null ? b.node : b.edgeTo;
			b.path.clear();
			List<String> p = net.path(from, mv.node()).nodes();
			b.path.addAll(b.node != null ? p.subList(1, p.size()) : p.subList(1, p.size()));
			b.destination = mv.node();
			b.status = TruckStatus.MOVING;
		}
		case TruckAction.StartLoading sl -> {
			Site s = sites.get(sl.neighbourhoodId());
			if (s == null) {
				reject(b, a, "UNKNOWN_NEIGHBOURHOOD");
				return;
			}
			if (b.status != TruckStatus.IDLE || !s.cfg.node().equals(b.node)) {
				reject(b, a, "NOT_AT_SITE");
				return;
			}
			if (s.loadingTruck != null) {
				reject(b, a, "LOADING_POINT_OCCUPIED_BY_" + s.loadingTruck);
				return;
			}
			CollectionPass p = s.passes.get(sl.requestId());
			if (p == null || !p.truckId.equals(b.cfg.id()) || p.version != sl.assignmentVersion()
					|| (p.used && !p.standing)) {
				reject(b, a, "NO_VALID_PASS");
				return;
			}
			if (!p.standing) {
				p.used = true;
			}
			b.loading = new LoadingSession(s.cfg.id(), sl.requestId(), b.cfg.serviceSetupMinutes(), now());
			s.loadingTruck = b.cfg.id();
			b.status = TruckStatus.LOADING;
			notify(b.cfg.id(), new PhysicalEvent.LoadingStarted(now(), s.cfg.id(), sl.requestId(), b.cfg.id()));
			notify(s.cfg.id(), new PhysicalEvent.LoadingStarted(now(), s.cfg.id(), sl.requestId(), b.cfg.id()));
			rec().event(EventType.LOADING_STARTED, List.of(b.cfg.id(), s.cfg.id()),
					Map.of("request", sl.requestId(), "siteStockKg", s.stock.total()),
					b.cfg.id() + " started loading at " + s.cfg.id() + " (" + sl.requestId() + ")");
		}
		case TruckAction.JoinQueue jq -> {
			Facility f = facilities.get(jq.facilityId());
			if (f == null) {
				reject(b, a, "UNKNOWN_FACILITY");
				return;
			}
			if (b.status != TruckStatus.IDLE || !f.cfg.node().equals(b.node)) {
				reject(b, a, "NOT_AT_FACILITY");
				return;
			}
			UnloadPass p = f.passes.get(jq.reservationId());
			if (p == null || p.revoked || p.used || !p.truckId.equals(b.cfg.id())) {
				reject(b, a, "NO_VALID_RESERVATION");
				return;
			}
			if (b.load.get(p.type) <= EPS) {
				reject(b, a, "NOTHING_TO_UNLOAD");
				return;
			}
			f.queue.add(new QueuedTruck(b.cfg.id(), jq.reservationId(), now()));
			b.status = TruckStatus.QUEUED;
			b.queuedAt = f.cfg.id();
			notify(b.cfg.id(), new PhysicalEvent.QueueJoined(now(), f.cfg.id(), jq.reservationId(), b.cfg.id()));
			notify(f.cfg.id(), new PhysicalEvent.QueueJoined(now(), f.cfg.id(), jq.reservationId(), b.cfg.id()));
			rec().event(EventType.QUEUE_JOINED, List.of(b.cfg.id(), f.cfg.id()),
					Map.of("reservation", jq.reservationId(), "queueLength", f.queue.size()),
					b.cfg.id() + " joined the queue at " + f.cfg.id());
		}
		}
	}

	private void move(TruckBody b) {
		RoadNetwork net = ctx.network();
		double budget = ctx.config().truckSpeedKmPerMin();
		b.active = true;
		while (budget > EPS) {
			if (b.node != null) {
				if (b.path.isEmpty()) {
					break;
				}
				String nxt = b.path.poll();
				b.edgeFrom = b.node;
				b.edgeTo = nxt;
				b.edgeKm = net.edgeKm(b.node, nxt);
				b.edgeProgress = 0;
				b.node = null;
			}
			double step = Math.min(budget, b.edgeKm - b.edgeProgress);
			b.edgeProgress += step;
			b.odometer += step;
			budget -= step;
			if (b.edgeProgress >= b.edgeKm - EPS) {
				b.node = b.edgeTo;
				b.edgeFrom = null;
				b.edgeTo = null;
				b.edgeProgress = 0;
				b.edgeKm = 0;
				if (b.path.isEmpty()) {
					break;
				}
			}
		}
		if (b.node != null && b.path.isEmpty()) {
			b.status = TruckStatus.IDLE;
			b.destination = null;
			notify(b.cfg.id(), new PhysicalEvent.Arrived(now(), b.node));
			rec().event(EventType.TRUCK_ARRIVED, List.of(b.cfg.id(), b.node), null,
					b.cfg.id() + " arrived at " + b.node);
		}
	}

	private void loadStep(TruckBody b) {
		LoadingSession s = b.loading;
		Site site = sites.get(s.site);
		b.active = true;
		if (s.setupRemaining > 0) {
			s.setupRemaining--;
			return;
		}
		double freeR = b.cfg.recyclableCapacityKg() - b.load.recyclable();
		double freeS = b.cfg.residualCapacityKg() - b.load.residual();
		double takeR = Math.max(0, Math.min(site.stock.recyclable(), freeR));
		double takeS = Math.max(0, Math.min(site.stock.residual(), freeS));
		double total = takeR + takeS;
		double rate = b.cfg.loadingRateKgPerMin();
		if (total > rate) {
			double f = rate / total;
			takeR *= f;
			takeS *= f;
		}
		if (takeR + takeS > EPS) {
			Load take = new Load(takeR, takeS);
			site.stock = site.stock.minus(take);
			b.load = b.load.plus(take);
			s.collected = s.collected.plus(take);
			collected = collected.plus(take);
		}
		double remainingR = Math.min(site.stock.recyclable(), b.cfg.recyclableCapacityKg() - b.load.recyclable());
		double remainingS = Math.min(site.stock.residual(), b.cfg.residualCapacityKg() - b.load.residual());
		if (remainingR + remainingS <= ctx.protocol().loadingMinLeftoverKg()) {
			boolean full = (site.stock.recyclable() > ctx.protocol().loadingMinLeftoverKg()
					&& b.cfg.recyclableCapacityKg() - b.load.recyclable() < 1)
					|| (site.stock.residual() > ctx.protocol().loadingMinLeftoverKg()
							&& b.cfg.residualCapacityKg() - b.load.residual() < 1);
			finishLoading(b, full ? "TRUCK_FULL" : "SITE_CLEARED", false);
		}
	}

	private void finishLoading(TruckBody b, String reason, boolean interrupted) {
		LoadingSession s = b.loading;
		Site site = sites.get(s.site);
		int t = now();
		PhysicalEvent.LoadingFinished ev = new PhysicalEvent.LoadingFinished(t, site.cfg.id(), s.requestId,
				b.cfg.id(), s.collected, site.stock, reason, s.startTick, interrupted);
		notify(b.cfg.id(), ev);
		notify(site.cfg.id(), ev);
		rec().event(interrupted ? EventType.LOADING_INTERRUPTED : EventType.LOADING_FINISHED,
				List.of(b.cfg.id(), site.cfg.id()),
				Map.of("request", s.requestId, "collectedRecyclableKg", s.collected.recyclable(),
						"collectedResidualKg", s.collected.residual(), "leftRecyclableKg", site.stock.recyclable(),
						"leftResidualKg", site.stock.residual(), "reason", reason),
				b.cfg.id() + (interrupted ? " loading interrupted at " : " finished loading at ") + site.cfg.id()
						+ ": collected " + s.collected + ", left " + site.stock + " (" + reason + ")");
		site.loadingTruck = null;
		if (!interrupted) {
			site.urgency = site.cfg.urgency() == null ? Urgency.NORMAL : site.cfg.urgency();
		}
		b.loading = null;
		b.status = TruckStatus.IDLE;
	}

	private void admit(Facility f) {
		int t = now();
		// Remove queued trucks whose reservation became invalid, regardless of bay availability.
		for (Iterator<QueuedTruck> it = f.queue.iterator(); it.hasNext();) {
			QueuedTruck q = it.next();
			UnloadPass p = f.passes.get(q.reservationId());
			if (p == null || p.revoked) {
				it.remove();
				leaveQueue(f, q, "RESERVATION_INVALID");
			}
		}
		f.queue.sort(Comparator.comparingInt((QueuedTruck q) -> f.passes.get(q.reservationId()).startTick)
				.thenComparingInt(QueuedTruck::arrivalTick).thenComparing(QueuedTruck::truckId));
		while (f.unloading.size() < f.bays && !f.queue.isEmpty()) {
			QueuedTruck q = f.queue.remove(0);
			UnloadPass p = f.passes.get(q.reservationId());
			TruckBody b = trucks.get(q.truckId());
			double qty = Math.min(b.load.get(p.type), p.qty);
			double inProgress = f.unloading.values().stream().mapToDouble(u -> u.qty).sum();
			if (qty <= EPS) {
				leaveQueue(f, q, "NOTHING_TO_UNLOAD");
				continue;
			}
			if (f.received.total() + inProgress + qty > f.cfg.capacityKg() + EPS) {
				leaveQueue(f, q, "FACILITY_CAPACITY_EXCEEDED");
				continue;
			}
			p.used = true;
			UnloadingSession u = new UnloadingSession(f.cfg.id(), q.reservationId(), p.type, qty,
					f.cfg.unloadMinutes(), t);
			b.unloading = u;
			b.queuedAt = null;
			b.status = TruckStatus.UNLOADING;
			f.unloading.put(b.cfg.id(), u);
			notify(b.cfg.id(), new PhysicalEvent.UnloadingStarted(t, f.cfg.id(), q.reservationId(), b.cfg.id(),
					p.type, qty));
			notify(f.cfg.id(), new PhysicalEvent.UnloadingStarted(t, f.cfg.id(), q.reservationId(), b.cfg.id(),
					p.type, qty));
			rec().event(EventType.UNLOADING_STARTED, List.of(b.cfg.id(), f.cfg.id()),
					Map.of("reservation", q.reservationId(), "qty", qty, "waitedMin", t - q.arrivalTick()),
					String.format(Locale.ROOT, "%s started unloading %.0f kg %s at %s", b.cfg.id(), qty, p.type,
							f.cfg.id()));
		}
	}

	private void leaveQueue(Facility f, QueuedTruck q, String reason) {
		TruckBody b = trucks.get(q.truckId());
		b.status = TruckStatus.IDLE;
		b.queuedAt = null;
		notify(b.cfg.id(), new PhysicalEvent.QueueLeft(now(), f.cfg.id(), q.reservationId(), b.cfg.id(), reason));
		notify(f.cfg.id(), new PhysicalEvent.QueueLeft(now(), f.cfg.id(), q.reservationId(), b.cfg.id(), reason));
		rec().event(EventType.QUEUE_LEFT, List.of(b.cfg.id(), f.cfg.id()),
				Map.of("reservation", q.reservationId(), "reason", reason),
				b.cfg.id() + " removed from queue at " + f.cfg.id() + " (" + reason + ")");
	}

	private void unloadStep(TruckBody b) {
		UnloadingSession u = b.unloading;
		b.active = true;
		u.remaining--;
		if (u.remaining > 0) {
			return;
		}
		Facility f = facilities.get(u.facility);
		Load moved = Load.of(u.type, u.qty);
		// Atomic transfer validation: the truck still carries it and the facility accepts it.
		if (b.load.get(u.type) + EPS < u.qty || !f.cfg.accepts().contains(u.type)
				|| f.received.total() + u.qty > f.cfg.capacityKg() + EPS) {
			throw new IllegalStateException("Invalid unloading transfer " + u.reservationId);
		}
		b.load = b.load.minus(moved);
		f.received = f.received.plus(moved);
		f.unloading.remove(b.cfg.id());
		b.unloading = null;
		b.status = TruckStatus.IDLE;
		int t = now();
		notify(b.cfg.id(), new PhysicalEvent.UnloadingFinished(t, f.cfg.id(), u.reservationId, b.cfg.id(), u.type,
				u.qty));
		notify(f.cfg.id(), new PhysicalEvent.UnloadingFinished(t, f.cfg.id(), u.reservationId, b.cfg.id(), u.type,
				u.qty));
		rec().event(EventType.UNLOADING_FINISHED, List.of(b.cfg.id(), f.cfg.id()),
				Map.of("reservation", u.reservationId, "qty", u.qty, "type", u.type.name()),
				String.format(Locale.ROOT, "%s delivered %.0f kg %s to %s", b.cfg.id(), u.qty, u.type, f.cfg.id()));
	}

	// ------------------------------------------------------------------ phase: RECORD

	/** Mass balance, metrics and snapshot for the tick. */
	public void recordPhase() {
		int t = now();
		RoadNetwork net = ctx.network();
		Load inN = Load.ZERO;
		for (Site s : sites.values()) {
			inN = inN.plus(s.stock);
		}
		Load onT = Load.ZERO;
		for (TruckBody b : trucks.values()) {
			onT = onT.plus(b.load);
		}
		Load del = Load.ZERO;
		Map<String, Double> delivered = new TreeMap<>();
		for (Facility f : facilities.values()) {
			del = del.plus(f.received);
			delivered.put(f.cfg.id(), f.received.total());
		}
		Load in = initial.plus(generated).plus(added);
		double errR = in.recyclable() - inN.recyclable() - onT.recyclable() - del.recyclable();
		double errS = in.residual() - inN.residual() - onT.residual() - del.residual();
		double err = Math.abs(errR) + Math.abs(errS);
		lastMassError = err;
		if (err > MASS_TOLERANCE_KG) {
			massViolations++;
			rec().event(EventType.MASS_BALANCE_VIOLATION, List.of(), Map.of("errorKg", err),
					String.format(Locale.ROOT, "Mass balance violated by %.4f kg", err));
		}
		LedgerSnap ledger = new LedgerSnap(arr(initial), arr(generated), arr(added), arr(inN), arr(onT), arr(del),
				err);

		List<TruckSnap> ts = new ArrayList<>();
		Map<String, Double> util = new TreeMap<>();
		Map<String, Double> km = new TreeMap<>();
		int broken = 0;
		for (TruckBody b : trucks.values()) {
			double x;
			double y;
			double frac = 0;
			List<String> route = new ArrayList<>();
			if (b.node != null) {
				x = net.node(b.node).x();
				y = net.node(b.node).y();
			} else {
				frac = b.edgeKm <= 0 ? 0 : b.edgeProgress / b.edgeKm;
				RoadNetwork.Node a = net.node(b.edgeFrom);
				RoadNetwork.Node c = net.node(b.edgeTo);
				x = a.x() + (c.x() - a.x()) * frac;
				y = a.y() + (c.y() - a.y()) * frac;
				route.add(b.edgeTo);
			}
			route.addAll(b.path);
			int elapsed = t + 1 - b.cfg.availableFromTick();
			util.put(b.cfg.id(), elapsed <= 0 ? 0.0 : (double) b.busy / elapsed);
			km.put(b.cfg.id(), b.odometer);
			if (b.status == TruckStatus.BROKEN) {
				broken++;
			}
			ts.add(new TruckSnap(b.cfg.id(), b.cfg.name(), b.status.name(), b.node, b.edgeFrom, b.edgeTo, frac, x, y,
					route, b.load.recyclable(), b.load.residual(), b.cfg.recyclableCapacityKg(),
					b.cfg.residualCapacityKg(), b.odometer, b.busy, b.brokenUntil, activity(b)));
		}
		List<NeighbourhoodSnap> ns = new ArrayList<>();
		for (Site s : sites.values()) {
			RoadNetwork.Node nd = net.node(s.cfg.node());
			ns.add(new NeighbourhoodSnap(s.cfg.id(), s.cfg.name(), s.cfg.node(), nd.x(), nd.y(), s.stock.recyclable(),
					s.stock.residual(), s.cfg.storageCapacityKg(),
					Math.max(0, s.stock.total() - s.cfg.storageCapacityKg()), s.urgency.name(), s.loadingTruck, ""));
		}
		List<FacilitySnap> fs = new ArrayList<>();
		for (Facility f : facilities.values()) {
			RoadNetwork.Node nd = net.node(f.cfg.node());
			List<String> unl = f.unloading.entrySet().stream()
					.map(e -> e.getKey() + " (" + e.getValue().remaining + " min left)").toList();
			List<String> q = f.queue.stream().map(QueuedTruck::truckId).toList();
			fs.add(new FacilitySnap(f.cfg.id(), f.cfg.name(), f.cfg.node(), nd.x(), nd.y(),
					f.cfg.accepts().stream().map(Enum::name).toList(), f.received.total(), f.cfg.capacityKg(), f.bays,
					f.cfg.bays(), unl, q));
		}
		boolean last = t >= ctx.config().durationMinutes() - 1;
		rec().endOfTick(new PhysicalState(t, ts, ns, fs, ledger, collected, delivered, util, km, broken), err, last);
	}

	private String activity(TruckBody b) {
		return switch (b.status) {
		case UNAVAILABLE -> "not yet available (from tick " + b.cfg.availableFromTick() + ")";
		case IDLE -> "idle at " + (b.node != null ? b.node : b.edgeFrom + "-" + b.edgeTo);
		case MOVING -> "driving to " + b.destination;
		case LOADING -> "loading at " + b.loading.site + " (" + b.loading.requestId + ")";
		case QUEUED -> "queued at " + b.queuedAt;
		case UNLOADING -> "unloading at " + b.unloading.facility + " (" + b.unloading.remaining + " min left)";
		case BROKEN -> "BROKEN until tick " + b.brokenUntil;
		};
	}

	private static double[] arr(Load l) {
		return new double[] { l.recyclable(), l.residual() };
	}

	// ------------------------------------------------------------------ queries for tests / session

	public int massViolations() {
		return massViolations;
	}

	public double lastMassError() {
		return lastMassError;
	}

	/** Snapshot of facility capacities (id to [received, capacity]) for tests. */
	public Map<String, double[]> facilityTotals() {
		Map<String, double[]> m = new LinkedHashMap<>();
		facilities.forEach((k, f) -> m.put(k, new double[] { f.received.total(), f.cfg.capacityKg() }));
		return m;
	}
}
