package lk.cleanlanka.mas.sim;

import java.util.List;

import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;

/**
 * Immutable frame published by {@link WasteViewer} to the dashboard after each tick: the
 * world snapshot plus the message and event records produced since the previous frame.
 */
public record UiFrame(String runId, WorldSnapshot snapshot, List<MessageRecord> newMessages,
		List<SimEvent> newEvents, boolean finished) {

	public UiFrame {
		newMessages = List.copyOf(newMessages);
		newEvents = List.copyOf(newEvents);
	}
}
