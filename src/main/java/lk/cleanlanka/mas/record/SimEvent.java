package lk.cleanlanka.mas.record;

import java.util.List;
import java.util.Map;

/**
 * One ordered domain event. {@code seq} is a run-wide sequence number shared with
 * {@link MessageRecord}, so events and messages interleave in a single total order.
 */
public record SimEvent(String runId, long seq, int tick, String phase, EventType type, List<String> entities,
		Map<String, Object> details, String text) {

	public SimEvent {
		entities = entities == null ? List.of() : List.copyOf(entities);
		details = details == null ? Map.of() : Map.copyOf(details);
	}

	public enum EventType {
		RUN_STARTED, RUN_FINISHED,
		WASTE_GENERATED, URGENT_WASTE_ADDED, URGENCY_RAISED,
		TRUCK_AVAILABLE, TRUCK_ARRIVED, TRUCK_BROKEN_DOWN, TRUCK_REPAIRED,
		LOADING_STARTED, LOADING_FINISHED, LOADING_INTERRUPTED,
		QUEUE_JOINED, QUEUE_LEFT, UNLOADING_STARTED, UNLOADING_FINISHED, UNLOADING_ABORTED,
		FACILITY_BAYS_CHANGED,
		ACTION_REJECTED,
		REQUEST_OPENED, REQUEST_REOPENED, ASSIGNMENT_CONFIRMED, ASSIGNMENT_CANCELLED, REQUEST_COMPLETED,
		REQUEST_PARTIAL, REQUEST_UNSERVED, REALLOCATION_STARTED, REALLOCATION_RESULT,
		RESERVATION_OFFERED, RESERVATION_CONFIRMED, RESERVATION_EXPIRED, RESERVATION_CANCELLED,
		PASS_ISSUED, PASS_REVOKED,
		DECISION,
		OVERFLOW_STARTED, OVERFLOW_ENDED,
		MASS_BALANCE_VIOLATION,
		COMMAND_APPLIED, COMMAND_REJECTED
	}
}
