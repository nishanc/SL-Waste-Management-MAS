package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.TruckConfig;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.sim.SimulationSession;

/** Contract-net behaviour verified on the actual recorded message trace. */
class NegotiationProtocolTest {

	@Test
	void normalNegotiationFollowsCfpBidAwardAcceptComplete() {
		RunRecord r = TestRuns.preset(ExperimentPreset.B_COORDINATED);
		List<SimEvent> confirmed = TestRuns.events(r, EventType.ASSIGNMENT_CONFIRMED);
		assertFalse(confirmed.isEmpty(), "some assignments were confirmed");
		for (SimEvent e : confirmed) {
			String req = (String) e.details().get("request");
			String truck = e.entities().get(1);
			List<MessageRecord> conv = TestRuns.messages(r,
					m -> m.status() == Status.SENT && req.equals(m.conversationId()));
			int cfp = indexOf(conv, "COLLECTION_REQUEST", null);
			int bid = indexOf(conv, "BID", truck);
			int award = indexOfTo(conv, "AWARD", truck);
			int accept = indexOf(conv, "ACCEPT", truck);
			assertTrue(cfp >= 0 && bid > cfp && award > bid && accept > award,
					req + ": expected cfp < bid < award < accept, got " + cfp + "," + bid + "," + award + "," + accept);
			assertEquals("cfp", conv.get(cfp).performative());
			assertEquals("propose", conv.get(bid).performative());
			assertEquals("accept-proposal", conv.get(award).performative());
			assertEquals("agree", conv.get(accept).performative());
		}
		long completes = TestRuns.messages(r, m -> m.status() == Status.SENT && m.type().equals("COMPLETE")).size();
		assertTrue(completes > 0, "trucks sent COMPLETE");
	}

	private static int indexOf(List<MessageRecord> l, String type, String sender) {
		for (int i = 0; i < l.size(); i++) {
			if (l.get(i).type().equals(type) && (sender == null || l.get(i).sender().equals(sender))) {
				return i;
			}
		}
		return -1;
	}

	private static int indexOfTo(List<MessageRecord> l, String type, String receiver) {
		for (int i = 0; i < l.size(); i++) {
			if (l.get(i).type().equals(type) && l.get(i).receivers().contains(receiver)) {
				return i;
			}
		}
		return -1;
	}

	@Test
	void everySuccessfulSendIsReceivedByEachReceiver() {
		RunRecord r = TestRuns.preset(ExperimentPreset.C_BREAKDOWN);
		Set<String> received = new HashSet<>();
		for (MessageRecord m : r.messages()) {
			if (m.status() == Status.RECEIVED) {
				received.add(m.messageId() + "|" + m.agent());
			}
		}
		int lastTick = r.scenario().durationMinutes() - 1;
		for (MessageRecord m : r.messages()) {
			// Messages sent during the final tick are in flight when the run ends (the next
			// tick, in which they would be read, is never simulated).
			if (m.status() == Status.SENT && m.tick() < lastTick) {
				for (String rcv : m.receivers()) {
					assertTrue(received.contains(m.messageId() + "|" + rcv),
							"message " + m.messageId() + " " + m.type() + " never received by " + rcv);
				}
			}
		}
	}

	@Test
	void noRequestIsCollectedTwiceAndLoadingAlwaysHadAConfirmedAssignment() {
		for (ExperimentPreset p : List.of(ExperimentPreset.B_COORDINATED, ExperimentPreset.C_BREAKDOWN,
				ExperimentPreset.D_URGENT)) {
			RunRecord r = TestRuns.preset(p);
			Map<String, String> confirmedTruck = new HashMap<>();
			Set<String> loaded = new HashSet<>();
			for (SimEvent e : r.events()) {
				if (e.type() == EventType.ASSIGNMENT_CONFIRMED) {
					confirmedTruck.put((String) e.details().get("request"), e.entities().get(1));
				}
				if (e.type() == EventType.LOADING_STARTED) {
					String req = (String) e.details().get("request");
					assertTrue(loaded.add(req), p + ": request " + req + " loaded twice");
					assertEquals(confirmedTruck.get(req), e.entities().get(0),
							p + ": " + req + " loaded by a truck without the current confirmed assignment");
				}
			}
		}
	}

	@Test
	void conflictingAwardsAreRevalidatedByTheTruck() {
		// One truck that may hold a single commitment; two neighbourhoods request at tick 0.
		ScenarioConfig base = TestRuns.base();
		TruckConfig t1 = base.truck("T1");
		TruckConfig single = new TruckConfig("T1", t1.name(), t1.startNode(), t1.recyclableCapacityKg(),
				t1.residualCapacityKg(), t1.loadingRateKgPerMin(), t1.serviceSetupMinutes(), 0, 1, List.of());
		ScenarioConfig cfg = base.withTrucks(List.of(single)).withDuration(30);
		RunRecord r = SimulationSession.runHeadless(cfg, "conflict-test");
		List<MessageRecord> rejects = TestRuns.messages(r,
				m -> m.status() == Status.SENT && m.type().equals("REJECT") && m.summary().startsWith("BUSY"));
		assertFalse(rejects.isEmpty(), "second concurrent award must be rejected as BUSY");
		long confirmedBeforeFirstCompletion = TestRuns.events(r, EventType.ASSIGNMENT_CONFIRMED).stream()
				.filter(e -> e.tick() <= 2).count();
		assertEquals(1, confirmedBeforeFirstCompletion, "only one award may be confirmed while the truck is full");
	}

	@Test
	void etaDegradedAwardsFallBackToTheNextBid() {
		RunRecord r = TestRuns.preset(ExperimentPreset.C_BREAKDOWN);
		List<MessageRecord> degraded = TestRuns.messages(r,
				m -> m.status() == Status.SENT && m.type().equals("REJECT") && m.summary().startsWith("ETA_DEGRADED"));
		assertFalse(degraded.isEmpty(), "trace contains an ETA_DEGRADED rejection");
		MessageRecord rej = degraded.get(0);
		boolean reawarded = r.messages().stream().anyMatch(m -> m.status() == Status.SENT && m.type().equals("AWARD")
				&& m.conversationId().equals(rej.conversationId()) && m.seq() > rej.seq()
				&& !m.receivers().contains(rej.sender()));
		assertTrue(reawarded, "neighbourhood awarded another truck after the rejection");
	}

	@Test
	void partialCollectionLeavesRemainderEligibleForLaterCollection() {
		ScenarioConfig base = TestRuns.base();
		ScenarioConfig cfg = base
				.withTrucks(List.of(new TruckConfig("T1", "Small truck", "DEPOT", 300, 400, 150, 2, 0, 3, List.of())))
				.withDuration(60);
		RunRecord r = SimulationSession.runHeadless(cfg, "partial-test");
		List<SimEvent> full = r.events().stream().filter(e -> e.type() == EventType.LOADING_FINISHED
				&& "TRUCK_FULL".equals(e.details().get("reason"))).toList();
		assertFalse(full.isEmpty(), "small truck fills up");
		SimEvent first = full.get(0);
		String n = first.entities().get(1);
		double left = ((Number) first.details().get("leftRecyclableKg")).doubleValue()
				+ ((Number) first.details().get("leftResidualKg")).doubleValue();
		assertTrue(left > 0, "uncollected remainder stays at the neighbourhood");
		assertTrue(TestRuns.events(r, EventType.REQUEST_PARTIAL).stream().anyMatch(e -> e.entities().contains(n)),
				"request closed as PARTIAL");
		assertTrue(TestRuns.events(r, EventType.REQUEST_OPENED).stream()
				.anyMatch(e -> e.entities().contains(n) && e.tick() > first.tick()),
				"neighbourhood requests the remainder again later");
		assertEquals(0, r.summary().massBalanceViolations());
	}

	@Test
	void fixedPlanBaselineDoesNotNegotiateCollections() {
		RunRecord r = TestRuns.preset(ExperimentPreset.A_FIXED_PLAN);
		assertTrue(TestRuns.messages(r, m -> m.type().equals("COLLECTION_REQUEST")).isEmpty());
		assertTrue(TestRuns.messages(r, m -> m.type().equals("AWARD")).isEmpty());
		// trucks still negotiate unloading slots with facilities
		assertFalse(TestRuns.messages(r, m -> m.type().equals("FACILITY_SLOT_CONFIRM")).isEmpty());
		// T1 visits its fixed route N1 -> N2 -> N1 ... in order
		List<String> t1Sites = TestRuns.events(r, EventType.LOADING_STARTED).stream()
				.filter(e -> e.entities().get(0).equals("T1")).map(e -> e.entities().get(1)).toList();
		for (int i = 0; i < t1Sites.size(); i++) {
			assertEquals(i % 2 == 0 ? "N1" : "N2", t1Sites.get(i), "fixed route order");
		}
	}
}
