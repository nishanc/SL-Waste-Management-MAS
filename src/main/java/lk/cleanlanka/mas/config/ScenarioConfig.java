package lk.cleanlanka.mas.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

import lk.cleanlanka.mas.model.RoadNetwork;
import lk.cleanlanka.mas.model.WasteType;

/**
 * Complete, immutable description of one simulation run. Loaded from JSON
 * ({@code src/main/resources/scenarios}) and saved verbatim in every run record.
 * Units: kilograms, kilometres, minutes (1 tick = 1 minute).
 */
public record ScenarioConfig(
		String name,
		String description,
		long seed,
		int durationMinutes,
		Mode mode,
		double truckSpeedKmPerMin,
		List<NodeConfig> nodes,
		List<RoadConfig> roads,
		List<NeighbourhoodConfig> neighbourhoods,
		List<TruckConfig> trucks,
		List<FacilityConfig> facilities,
		ProtocolConfig protocol,
		List<DisruptionConfig> disruptions) {

	/** Coordination mode: adaptive negotiation or the fixed-plan baseline. */
	public enum Mode {
		COORDINATED, FIXED_PLAN
	}

	/** Neighbourhood urgency levels and the weight they carry in bid evaluation. */
	public enum Urgency {
		NORMAL(1.0), HIGH(1.5), URGENT(2.5);

		public final double weight;

		Urgency(double weight) {
			this.weight = weight;
		}
	}

	public enum DisruptionType {
		BREAKDOWN, URGENT_REQUEST, FACILITY_BAYS
	}

	public record NodeConfig(String id, String label, String kind, double x, double y) {
	}

	public record RoadConfig(String from, String to, double km) {
	}

	public record Peak(int fromTick, int toTick, double multiplier) {
	}

	public record GenerationConfig(double recyclableKgPerMin, double residualKgPerMin, double noiseFraction,
			List<Peak> peaks, double burstProbabilityPerMin, double burstKg) {
		public GenerationConfig {
			peaks = peaks == null ? List.of() : List.copyOf(peaks);
		}
	}

	public record NeighbourhoodConfig(String id, String name, String node, double storageCapacityKg,
			double initialRecyclableKg, double initialResidualKg, double requestThresholdFraction,
			int serviceWindowStart, int serviceWindowEnd, Urgency urgency, GenerationConfig generation) {
	}

	public record TruckConfig(String id, String name, String startNode, double recyclableCapacityKg,
			double residualCapacityKg, double loadingRateKgPerMin, int serviceSetupMinutes, int availableFromTick,
			int maxCommitments, List<String> fixedRoute) {
		public TruckConfig {
			fixedRoute = fixedRoute == null ? List.of() : List.copyOf(fixedRoute);
		}

		public double capacity(WasteType t) {
			return t == WasteType.RECYCLABLE ? recyclableCapacityKg : residualCapacityKg;
		}

		public TruckConfig withAvailableFromTick(int tick) {
			return new TruckConfig(id, name, startNode, recyclableCapacityKg, residualCapacityKg, loadingRateKgPerMin,
					serviceSetupMinutes, tick, maxCommitments, fixedRoute);
		}
	}

	public record FacilityConfig(String id, String name, String node, String role, List<WasteType> accepts,
			double capacityKg, int bays, int unloadMinutes) {
		public FacilityConfig {
			accepts = List.copyOf(accepts);
		}
	}

	/** Protocol timing and policy parameters (all in ticks / kg). */
	public record ProtocolConfig(int bidWindowTicks, int acceptWindowTicks, int offerValidityTicks, int maxRetries,
			int retryBackoffTicks, int unservedCooldownTicks, int urgentMaxWaitMinutes,
			int reallocationMinGainMinutes, int maxReallocations, double unloadFillFraction,
			double minUsefulCollectKg, double minUnloadKg, int endOfShiftUnloadMinutes, int facilityNoShowGraceTicks,
			double loadingMinLeftoverKg, int slotRetryBackoffTicks) {

		public static ProtocolConfig defaults() {
			return new ProtocolConfig(1, 2, 2, 3, 2, 10, 20, 5, 2, 0.8, 100, 300, 25, 10, 25, 3);
		}
	}

	public record DisruptionConfig(DisruptionType type, int tick, String target, int repairMinutes,
			double recyclableKg, double residualKg, int bays, int durationMinutes) {

		public static DisruptionConfig breakdown(int tick, String truck, int repairMinutes) {
			return new DisruptionConfig(DisruptionType.BREAKDOWN, tick, truck, repairMinutes, 0, 0, 0, 0);
		}

		public static DisruptionConfig urgent(int tick, String neighbourhood, double r, double s) {
			return new DisruptionConfig(DisruptionType.URGENT_REQUEST, tick, neighbourhood, 0, r, s, 0, 0);
		}

		public static DisruptionConfig facilityBays(int tick, String facility, int bays, int duration) {
			return new DisruptionConfig(DisruptionType.FACILITY_BAYS, tick, facility, 0, 0, 0, bays, duration);
		}
	}

	public ScenarioConfig {
		Objects.requireNonNull(name, "name");
		mode = mode == null ? Mode.COORDINATED : mode;
		protocol = protocol == null ? ProtocolConfig.defaults() : protocol;
		disruptions = disruptions == null ? List.of() : List.copyOf(disruptions);
		nodes = List.copyOf(nodes);
		roads = List.copyOf(roads);
		neighbourhoods = List.copyOf(neighbourhoods);
		trucks = List.copyOf(trucks);
		facilities = List.copyOf(facilities);
		description = description == null ? "" : description;
	}

	/** Builds the road graph and checks referential integrity of the whole scenario. */
	public RoadNetwork buildNetwork() {
		List<RoadNetwork.Node> ns = nodes.stream()
				.map(n -> new RoadNetwork.Node(n.id(), n.label(), n.kind(), n.x(), n.y())).toList();
		List<RoadNetwork.Edge> es = roads.stream().map(r -> new RoadNetwork.Edge(r.from(), r.to(), r.km())).toList();
		return new RoadNetwork(ns, es);
	}

	/** Throws {@link IllegalArgumentException} describing the first inconsistency found. */
	public void validate() {
		if (durationMinutes <= 0) {
			throw new IllegalArgumentException("durationMinutes must be > 0");
		}
		if (truckSpeedKmPerMin <= 0) {
			throw new IllegalArgumentException("truckSpeedKmPerMin must be > 0");
		}
		RoadNetwork net = buildNetwork();
		List<String> ids = new ArrayList<>();
		for (NeighbourhoodConfig n : neighbourhoods) {
			ids.add(n.id());
			require(net.hasNode(n.node()), "Neighbourhood " + n.id() + " node missing");
			require(n.storageCapacityKg() > 0, "Neighbourhood capacity must be > 0");
			require(n.initialRecyclableKg() >= 0 && n.initialResidualKg() >= 0, "Initial waste must be >= 0");
			require(n.serviceWindowEnd() > n.serviceWindowStart(), "Service window invalid for " + n.id());
			require(n.generation() != null, "Generation missing for " + n.id());
		}
		for (TruckConfig t : trucks) {
			ids.add(t.id());
			require(net.hasNode(t.startNode()), "Truck " + t.id() + " start node missing");
			require(t.recyclableCapacityKg() > 0 && t.residualCapacityKg() > 0, "Truck capacity must be > 0");
			require(t.loadingRateKgPerMin() > 0, "Loading rate must be > 0");
			require(t.maxCommitments() > 0, "maxCommitments must be > 0");
			for (String r : t.fixedRoute()) {
				require(neighbourhoods.stream().anyMatch(n -> n.id().equals(r)),
						"Fixed route of " + t.id() + " references unknown neighbourhood " + r);
			}
		}
		for (FacilityConfig f : facilities) {
			ids.add(f.id());
			require(net.hasNode(f.node()), "Facility " + f.id() + " node missing");
			require(f.bays() > 0 && f.unloadMinutes() > 0 && f.capacityKg() > 0, "Facility parameters invalid");
			require("recycler".equals(f.role()) || "disposal_operator".equals(f.role()),
					"Facility role must be recycler or disposal_operator");
		}
		for (WasteType w : WasteType.values()) {
			require(facilities.stream().anyMatch(f -> f.accepts().contains(w)), "No facility accepts " + w);
		}
		require(ids.stream().distinct().count() == ids.size(), "Agent identifiers must be unique");
		for (DisruptionConfig d : disruptions) {
			require(d.tick() >= 0 && d.tick() < durationMinutes, "Disruption tick out of range: " + d);
			switch (d.type()) {
			case BREAKDOWN -> require(trucks.stream().anyMatch(t -> t.id().equals(d.target())),
					"Breakdown target unknown: " + d.target());
			case URGENT_REQUEST -> require(neighbourhoods.stream().anyMatch(n -> n.id().equals(d.target())),
					"Urgent target unknown: " + d.target());
			case FACILITY_BAYS -> require(facilities.stream().anyMatch(f -> f.id().equals(d.target())),
					"Facility target unknown: " + d.target());
			}
		}
	}

	private static void require(boolean ok, String msg) {
		if (!ok) {
			throw new IllegalArgumentException(msg);
		}
	}

	public TruckConfig truck(String id) {
		return trucks.stream().filter(t -> t.id().equals(id)).findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Unknown truck " + id));
	}

	public NeighbourhoodConfig neighbourhood(String id) {
		return neighbourhoods.stream().filter(n -> n.id().equals(id)).findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Unknown neighbourhood " + id));
	}

	public FacilityConfig facility(String id) {
		return facilities.stream().filter(f -> f.id().equals(id)).findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Unknown facility " + id));
	}

	// ----- copy helpers used by experiment presets -----

	public ScenarioConfig withName(String newName, String newDescription) {
		return new ScenarioConfig(newName, newDescription, seed, durationMinutes, mode, truckSpeedKmPerMin, nodes,
				roads, neighbourhoods, trucks, facilities, protocol, disruptions);
	}

	public ScenarioConfig withSeed(long newSeed) {
		return new ScenarioConfig(name, description, newSeed, durationMinutes, mode, truckSpeedKmPerMin, nodes, roads,
				neighbourhoods, trucks, facilities, protocol, disruptions);
	}

	public ScenarioConfig withMode(Mode newMode) {
		return new ScenarioConfig(name, description, seed, durationMinutes, newMode, truckSpeedKmPerMin, nodes, roads,
				neighbourhoods, trucks, facilities, protocol, disruptions);
	}

	public ScenarioConfig withDuration(int minutes) {
		return new ScenarioConfig(name, description, seed, minutes, mode, truckSpeedKmPerMin, nodes, roads,
				neighbourhoods, trucks, facilities, protocol, disruptions);
	}

	public ScenarioConfig withDisruptions(List<DisruptionConfig> newDisruptions) {
		return new ScenarioConfig(name, description, seed, durationMinutes, mode, truckSpeedKmPerMin, nodes, roads,
				neighbourhoods, trucks, facilities, protocol, newDisruptions);
	}

	public ScenarioConfig plusDisruption(DisruptionConfig d) {
		List<DisruptionConfig> l = new ArrayList<>(disruptions);
		l.add(d);
		return withDisruptions(l);
	}

	public ScenarioConfig withTrucks(List<TruckConfig> newTrucks) {
		return new ScenarioConfig(name, description, seed, durationMinutes, mode, truckSpeedKmPerMin, nodes, roads,
				neighbourhoods, newTrucks, facilities, protocol, disruptions);
	}

	public ScenarioConfig withFacilities(List<FacilityConfig> newFacilities) {
		return new ScenarioConfig(name, description, seed, durationMinutes, mode, truckSpeedKmPerMin, nodes, roads,
				neighbourhoods, trucks, newFacilities, protocol, disruptions);
	}

	public ScenarioConfig withNeighbourhoods(List<NeighbourhoodConfig> newNeighbourhoods) {
		return new ScenarioConfig(name, description, seed, durationMinutes, mode, truckSpeedKmPerMin, nodes, roads,
				newNeighbourhoods, trucks, facilities, protocol, disruptions);
	}

	public ScenarioConfig withTruck(String truckId, UnaryOperator<TruckConfig> change) {
		List<TruckConfig> l = trucks.stream().map(t -> t.id().equals(truckId) ? change.apply(t) : t).toList();
		return new ScenarioConfig(name, description, seed, durationMinutes, mode, truckSpeedKmPerMin, nodes, roads,
				neighbourhoods, l, facilities, protocol, disruptions);
	}
}
