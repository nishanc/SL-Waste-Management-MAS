package lk.cleanlanka.mas.record;

import java.util.List;
import java.util.Map;

/**
 * Immutable state snapshots published to the dashboard and stored for replay. A replay
 * renders these snapshots directly; it never re-executes agent decisions.
 */
public final class Snapshots {

	private Snapshots() {
	}

	public record WorldSnapshot(int tick, boolean finished, List<TruckSnap> trucks,
			List<NeighbourhoodSnap> neighbourhoods, List<FacilitySnap> facilities, List<AgentView> agents,
			MetricSample metrics, LedgerSnap ledger) {
		public WorldSnapshot {
			trucks = List.copyOf(trucks);
			neighbourhoods = List.copyOf(neighbourhoods);
			facilities = List.copyOf(facilities);
			agents = List.copyOf(agents);
		}

		public AgentView agent(String id) {
			return agents.stream().filter(a -> a.id().equals(id)).findFirst().orElse(null);
		}
	}

	/**
	 * Physical truck state. {@code x,y} are interpolated map coordinates; {@code path} is
	 * the remaining node route the truck is physically following.
	 */
	public record TruckSnap(String id, String name, String status, String node, String edgeFrom, String edgeTo,
			double edgeFraction, double x, double y, List<String> path, double recyclableKg, double residualKg,
			double recyclableCapacityKg, double residualCapacityKg, double odometerKm, int busyMinutes,
			int brokenUntil, String activity) {
		public TruckSnap {
			path = List.copyOf(path);
		}
	}

	public record NeighbourhoodSnap(String id, String name, String node, double x, double y, double recyclableKg,
			double residualKg, double capacityKg, double overflowKg, String urgency, String loadingTruck,
			String requestState) {
	}

	public record FacilitySnap(String id, String name, String node, double x, double y, List<String> accepts,
			double receivedKg, double capacityKg, int baysAvailable, int baysConfigured, List<String> unloading,
			List<String> queue) {
		public FacilitySnap {
			accepts = List.copyOf(accepts);
			unloading = List.copyOf(unloading);
			queue = List.copyOf(queue);
		}
	}

	/** One decision with the reason the agent computed for it. */
	public record Decision(int tick, String action, String reason) {
	}

	/** An agent's own (private) perspective, shown in the inspector. */
	public record AgentView(String id, String kind, List<String> roles, String state,
			Map<String, String> observations, String inventory, List<String> commitments, List<Decision> decisions,
			List<String> receivedMessages) {
		public AgentView {
			roles = List.copyOf(roles);
			observations = Map.copyOf(observations);
			commitments = List.copyOf(commitments);
			decisions = List.copyOf(decisions);
			receivedMessages = List.copyOf(receivedMessages);
		}
	}

	/** Mass-balance ledger, kg by type: [recyclable, residual]. */
	public record LedgerSnap(double[] initial, double[] generated, double[] added, double[] inNeighbourhoods,
			double[] onTrucks, double[] delivered, double errorKg) {
	}
}
