package lk.cleanlanka.mas.sim;

import lk.cleanlanka.mas.model.Load;
import lk.cleanlanka.mas.model.WasteType;

/**
 * Something an agent physically senses about itself or its own site. The environment
 * queues these per agent; each agent drains only its own queue. They are local
 * observations, not messages.
 */
public sealed interface PhysicalEvent {

	int tick();

	record Arrived(int tick, String node) implements PhysicalEvent {
	}

	record LoadingStarted(int tick, String neighbourhoodId, String requestId, String truckId)
			implements PhysicalEvent {
	}

	/**
	 * End of a loading session.
	 *
	 * @param reason SITE_CLEARED, TRUCK_FULL or BREAKDOWN
	 */
	record LoadingFinished(int tick, String neighbourhoodId, String requestId, String truckId, Load collected,
			Load leftAtSite, String reason, int startTick, boolean interrupted) implements PhysicalEvent {
	}

	record QueueJoined(int tick, String facilityId, String reservationId, String truckId) implements PhysicalEvent {
	}

	record QueueLeft(int tick, String facilityId, String reservationId, String truckId, String reason)
			implements PhysicalEvent {
	}

	record UnloadingStarted(int tick, String facilityId, String reservationId, String truckId, WasteType type,
			double quantityKg) implements PhysicalEvent {
	}

	record UnloadingFinished(int tick, String facilityId, String reservationId, String truckId, WasteType type,
			double quantityKg) implements PhysicalEvent {
	}

	record UnloadingAborted(int tick, String facilityId, String reservationId, String truckId, String reason)
			implements PhysicalEvent {
	}

	record ActionRejected(int tick, String action, String reason) implements PhysicalEvent {
	}

	record BrokeDown(int tick, int repairAtTick, String during) implements PhysicalEvent {
	}

	record Repaired(int tick) implements PhysicalEvent {
	}

	record BecameAvailable(int tick) implements PhysicalEvent {
	}

	/** Residents/council raised an urgent call and extra waste was added. */
	record UrgentCall(int tick, Load added, String origin) implements PhysicalEvent {
	}

	record BaysChanged(int tick, int bays, int restoreAtTick) implements PhysicalEvent {
	}
}
