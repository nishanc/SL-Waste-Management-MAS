package lk.cleanlanka.mas.sim;

/**
 * Physical action intents submitted by a truck agent during its phase and executed and
 * validated by the environment in {@link Phase#PHYSICS}.
 */
public sealed interface TruckAction {

	/** Drive along the shortest road path to a node (re-routes from the next node if moving). */
	record MoveTo(String node) implements TruckAction {
	}

	/** Begin loading at a neighbourhood; requires a valid collection gate pass. */
	record StartLoading(String neighbourhoodId, String requestId, int assignmentVersion) implements TruckAction {
	}

	/** Join a facility's unloading queue; requires a valid unloading gate pass. */
	record JoinQueue(String facilityId, String reservationId) implements TruckAction {
	}
}
