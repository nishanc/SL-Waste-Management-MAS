package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.config.WorkloadPlan;
import lk.cleanlanka.mas.experiment.PairedComparison;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.sim.SimulationSession;

/** Repeated runs are identical; paired runs share external workload exactly. */
class DeterminismTest {

	static List<String> traceKey(RunRecord r) {
		return r.messages().stream().map((MessageRecord m) -> m.seq() + " " + m.tick() + " " + m.phase() + " "
				+ m.status() + " " + m.agent() + " " + m.messageId() + " " + m.type() + " " + m.content()).toList();
	}

	static List<String> eventKey(RunRecord r) {
		return r.events().stream().map((SimEvent e) -> e.seq() + " " + e.tick() + " " + e.type() + " "
				+ e.text().replace(r.runId(), "<run>")).toList();
	}

	@Test
	void sameSeedAndConfigurationGiveIdenticalRuns() {
		ScenarioConfig cfg = ExperimentPreset.C_BREAKDOWN.apply(TestRuns.base());
		RunRecord a = SimulationSession.runHeadless(cfg, "det-a");
		RunRecord b = SimulationSession.runHeadless(cfg, "det-b");
		assertNotEquals(a.runId(), b.runId());
		assertEquals(traceKey(a), traceKey(b), "message traces");
		assertEquals(eventKey(a), eventKey(b), "event logs");
		assertEquals(a.metrics(), b.metrics(), "metric series");
		assertEquals(-1, PairedComparison.firstDivergence(a, b));
	}

	@Test
	void pairedRunsShareTheExternalWorkload() {
		RunRecord b = TestRuns.preset(ExperimentPreset.B_COORDINATED);
		for (ExperimentPreset p : List.of(ExperimentPreset.A_FIXED_PLAN, ExperimentPreset.C_BREAKDOWN,
				ExperimentPreset.D_URGENT, ExperimentPreset.E_PERTURBATION)) {
			RunRecord o = TestRuns.preset(p);
			for (String n : b.workload().keySet()) {
				List<double[]> x = b.workload().get(n);
				List<double[]> y = o.workload().get(n);
				for (int t = 0; t < x.size(); t++) {
					assertEquals(x.get(t)[0], y.get(t)[0], 0.0, p + " " + n + " t" + t);
					assertEquals(x.get(t)[1], y.get(t)[1], 0.0, p + " " + n + " t" + t);
				}
			}
			// generated totals in the ledger are identical too (agents never consume this randomness)
			assertEquals(b.snapshots().get(119).ledger().generated()[0], o.snapshots().get(119).ledger().generated()[0],
					1e-9);
		}
	}

	@Test
	void workloadDependsOnlyOnSeedAndNeighbourhoods() {
		ScenarioConfig base = TestRuns.base();
		WorkloadPlan w1 = WorkloadPlan.generate(base);
		WorkloadPlan w2 = WorkloadPlan.generate(base.withTrucks(base.trucks().subList(0, 1)));
		WorkloadPlan w3 = WorkloadPlan.generate(base.withSeed(base.seed() + 1));
		assertEquals(w1.total("N1"), w2.total("N1"));
		assertNotEquals(w1.total("N1"), w3.total("N1"));
	}

	@Test
	void sensitivityExperimentDiffersOnlyInTheDocumentedPerturbation() {
		ScenarioConfig b = ExperimentPreset.B_COORDINATED.apply(TestRuns.base());
		ScenarioConfig e = ExperimentPreset.E_PERTURBATION.apply(TestRuns.base());
		assertEquals(b.truck("T1").availableFromTick() + 1, e.truck("T1").availableFromTick());
		assertEquals(b.truck("T2"), e.truck("T2"));
		assertEquals(b.neighbourhoods(), e.neighbourhoods());
		assertEquals(b.facilities(), e.facilities());
		assertEquals(b.disruptions(), e.disruptions());
		assertEquals(b.seed(), e.seed());
		PairedComparison c = PairedComparison.compare("s", TestRuns.preset(ExperimentPreset.B_COORDINATED),
				TestRuns.preset(ExperimentPreset.E_PERTURBATION), List.of(), true);
		assertTrue(c.sameWorkload());
		assertTrue(c.caveat().contains("does not prove"));
	}
}
