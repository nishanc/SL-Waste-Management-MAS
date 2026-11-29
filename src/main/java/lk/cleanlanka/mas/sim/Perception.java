package lk.cleanlanka.mas.sim;

import java.util.List;

import lk.cleanlanka.mas.model.Load;

/**
 * Local observations returned by the environment. Each agent can only obtain its own
 * perception; nothing here exposes another agent's private state.
 */
public final class Perception {

	private Perception() {
	}

	public enum TruckStatus {
		UNAVAILABLE, IDLE, MOVING, LOADING, QUEUED, UNLOADING, BROKEN
	}

	/**
	 * @param node        current node, or null while between nodes
	 * @param nextNode    node the truck will reach next (equals node when stopped at a node)
	 * @param kmToNext    remaining km to nextNode
	 * @param destination final node of the current route, or null
	 */
	public record TruckPerception(int tick, TruckStatus status, String node, String nextNode, double kmToNext,
			String destination, Load load, int unloadingRemaining, double odometerKm, int brokenUntil,
			List<PhysicalEvent> events) {
	}

	public record NeighbourhoodPerception(int tick, Load stock, double capacityKg, String loadingTruck,
			List<PhysicalEvent> events) {
	}

	public record QueuedTruck(String truckId, String reservationId, int arrivalTick) {
	}

	public record FacilityPerception(int tick, int baysAvailable, int baysConfigured, int restoreAtTick,
			List<String> unloadingReservations, List<QueuedTruck> queue, double receivedKg, double capacityKg,
			List<PhysicalEvent> events) {
	}
}
