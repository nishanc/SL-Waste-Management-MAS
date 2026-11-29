package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.FacilityConfig;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.FacilitySnap;
import lk.cleanlanka.mas.record.Snapshots.LedgerSnap;
import lk.cleanlanka.mas.record.Snapshots.NeighbourhoodSnap;
import lk.cleanlanka.mas.record.Snapshots.TruckSnap;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;
import lk.cleanlanka.mas.sim.SimulationSession;

/** Non-negativity, capacities and mass conservation hold at every tick of every preset. */
class IntegrityTest {

	@Test
	void massIsConservedAndCapacitiesRespectedInAllPresets() {
		for (ExperimentPreset p : ExperimentPreset.values()) {
			RunRecord r = TestRuns.preset(p);
			assertEquals(r.scenario().durationMinutes(), r.snapshots().size(), p + " simulated every tick");
			assertEquals(0, r.summary().massBalanceViolations(), p + " mass balance violations");
			for (WorldSnapshot s : r.snapshots()) {
				LedgerSnap l = s.ledger();
				for (int k = 0; k < 2; k++) {
					double in = l.initial()[k] + l.generated()[k] + l.added()[k];
					double out = l.inNeighbourhoods()[k] + l.onTrucks()[k] + l.delivered()[k];
					assertEquals(in, out, 1e-3, p + " tick " + s.tick() + " type " + k);
				}
				for (TruckSnap t : s.trucks()) {
					assertTrue(t.recyclableKg() >= 0 && t.residualKg() >= 0, "non-negative truck load");
					assertTrue(t.recyclableKg() <= t.recyclableCapacityKg() + 1e-6, p + " recyclable capacity");
					assertTrue(t.residualKg() <= t.residualCapacityKg() + 1e-6, p + " residual capacity");
				}
				for (NeighbourhoodSnap n : s.neighbourhoods()) {
					assertTrue(n.recyclableKg() >= 0 && n.residualKg() >= 0, "non-negative stock");
					assertTrue(n.overflowKg() <= n.recyclableKg() + n.residualKg() + 1e-9,
							"overflow is a subset of neighbourhood waste");
				}
				for (FacilitySnap f : s.facilities()) {
					assertTrue(f.receivedKg() <= f.capacityKg() + 1e-6, p + " facility capacity");
					assertTrue(f.unloading().size() <= f.baysConfigured(), "bays");
				}
			}
		}
	}

	@Test
	void facilityNeverExceedsReceivingCapacityWhenCapacityIsScarce() {
		ScenarioConfig base = TestRuns.base();
		List<FacilityConfig> facilities = base.facilities().stream()
				.map(f -> f.id().equals("RF") ? new FacilityConfig(f.id(), f.name(), f.node(), f.role(), f.accepts(), 900,
						f.bays(), f.unloadMinutes()) : f)
				.toList();
		RunRecord r = SimulationSession.runHeadless(base.withFacilities(facilities), "capacity-test");
		WorldSnapshot last = r.snapshots().get(r.snapshots().size() - 1);
		FacilitySnap rf = last.facilities().stream().filter(f -> f.id().equals("RF")).findFirst().orElseThrow();
		assertTrue(rf.receivedKg() <= 900 + 1e-6, "RF received " + rf.receivedKg());
		assertTrue(r.messages().stream().anyMatch(m -> m.type().equals("DECLINE") && m.sender().equals("RF")
				&& m.summary().startsWith("CAPACITY_EXHAUSTED")), "RF refuses when capacity is exhausted");
		assertEquals(0, r.summary().massBalanceViolations());
	}

	@Test
	void facilityDisruptionLimitsConcurrentUnloadingWithoutInterruptingIt() {
		RunRecord r = TestRuns.preset(ExperimentPreset.F_FACILITY_DISRUPTION);
		assertTrue(r.events().stream().anyMatch(e -> e.type() == EventType.FACILITY_BAYS_CHANGED));
		assertTrue(r.events().stream().noneMatch(e -> e.type() == EventType.UNLOADING_ABORTED),
				"bay reduction never aborts an unloading in progress");
		for (WorldSnapshot s : r.snapshots()) {
			FacilitySnap wf = s.facilities().stream().filter(f -> f.id().equals("WF")).findFirst().orElseThrow();
			if (s.tick() >= 31 && s.tick() < 70) {
				assertEquals(1, wf.baysAvailable());
			}
		}
		// After the reduction no unloading may start while one is already in progress at WF
		r.events().stream().filter(e -> e.type() == EventType.UNLOADING_STARTED && e.entities().contains("WF")
				&& e.tick() >= 31 && e.tick() < 70).forEach(e -> {
					WorldSnapshot s = r.snapshotAt(e.tick());
					FacilitySnap wf = s.facilities().stream().filter(f -> f.id().equals("WF")).findFirst().orElseThrow();
					assertTrue(wf.unloading().size() <= 1, "tick " + e.tick() + ": " + wf.unloading());
				});
	}
}
