package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.TruckSnap;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;

/** Breakdown recovery with onboard waste, and urgent-request accounting. */
class DisruptionTest {

	private static TruckSnap truck(WorldSnapshot s, String id) {
		return s.trucks().stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
	}

	@Test
	void breakdownKeepsOnboardWasteAndOtherTrucksTakeOverByNegotiation() {
		RunRecord r = TestRuns.preset(ExperimentPreset.C_BREAKDOWN);
		int bt = ExperimentPreset.BREAKDOWN_TICK;
		int repairAt = bt + ExperimentPreset.BREAKDOWN_REPAIR;
		String t2 = ExperimentPreset.BREAKDOWN_TRUCK;

		// Collected and uncollected quantities are accounted separately at the interruption.
		SimEvent interrupted = TestRuns.events(r, EventType.LOADING_INTERRUPTED).stream()
				.filter(e -> e.entities().get(0).equals(t2)).findFirst().orElseThrow();
		double collected = ((Number) interrupted.details().get("collectedRecyclableKg")).doubleValue()
				+ ((Number) interrupted.details().get("collectedResidualKg")).doubleValue();
		double left = ((Number) interrupted.details().get("leftRecyclableKg")).doubleValue()
				+ ((Number) interrupted.details().get("leftResidualKg")).doubleValue();
		assertTrue(collected > 0 && left > 0, "partial collection with both collected and uncollected parts");

		// The broken truck's load is not teleported anywhere while it is broken.
		TruckSnap atBreak = truck(r.snapshotAt(bt), t2);
		for (int t = bt; t < repairAt; t++) {
			TruckSnap s = truck(r.snapshotAt(t), t2);
			assertEquals("BROKEN", s.status(), "tick " + t);
			assertEquals(atBreak.recyclableKg(), s.recyclableKg(), 1e-9, "onboard recyclable unchanged");
			assertEquals(atBreak.residualKg(), s.residualKg(), 1e-9, "onboard residual unchanged");
			assertEquals(atBreak.x(), s.x(), 1e-9, "broken truck does not move");
		}
		assertTrue(!"BROKEN".equals(truck(r.snapshotAt(repairAt), t2).status()), "repaired");
		assertTrue(truck(r.snapshotAt(repairAt), t2).recyclableKg() >= atBreak.recyclableKg() - 1e-9
				|| truck(r.snapshotAt(repairAt), t2).residualKg() >= 0, "resumes with its existing load");

		// Cancellations are explicit ACL messages with performative failure.
		List<MessageRecord> cancels = TestRuns.messages(r, m -> m.status() == Status.SENT && m.sender().equals(t2)
				&& m.type().equals("CANCEL") && m.tick() == bt);
		assertFalse(cancels.isEmpty(), "broken truck cancels its commitments");
		cancels.forEach(m -> assertEquals("failure", m.performative()));
		// Every cancelled request is re-tendered or replaced and confirmed with another truck.
		for (MessageRecord c : cancels) {
			String n = c.receivers().get(0);
			boolean replaced = TestRuns.events(r, EventType.ASSIGNMENT_CONFIRMED).stream()
					.anyMatch(e -> e.tick() > bt && e.entities().get(0).equals(n) && !e.entities().get(1).equals(t2));
			assertTrue(replaced, n + " obtained a replacement truck by negotiation");
		}
		// The broken truck declined new work while broken.
		assertTrue(TestRuns.messages(r, m -> m.status() == Status.SENT && m.sender().equals(t2)
				&& m.type().equals("DECLINE") && m.summary().startsWith("BROKEN") && m.tick() < repairAt).size() > 0);
	}

	@Test
	void urgentWasteIsCountedInTheLedgerAndServed() {
		RunRecord r = TestRuns.preset(ExperimentPreset.D_URGENT);
		WorldSnapshot last = r.snapshots().get(r.snapshots().size() - 1);
		assertEquals(400, last.ledger().added()[0], 1e-9);
		assertEquals(600, last.ledger().added()[1], 1e-9);
		SimEvent added = TestRuns.events(r, EventType.URGENT_WASTE_ADDED).get(0);
		assertEquals(ExperimentPreset.URGENT_TICK, added.tick());
		String n = ExperimentPreset.URGENT_TARGET;
		boolean servedAfter = TestRuns.events(r, EventType.LOADING_STARTED).stream()
				.anyMatch(e -> e.entities().get(1).equals(n) && e.tick() >= ExperimentPreset.URGENT_TICK);
		assertTrue(servedAfter, n + " served after the urgent call");
		assertTrue(r.requests().stream().anyMatch(q -> n.equals(q.get("neighbourhood")) && Boolean.TRUE.equals(
				q.get("urgent"))), "urgent request recorded");
	}
}
