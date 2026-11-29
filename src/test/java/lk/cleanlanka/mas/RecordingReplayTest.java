package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.RunIO;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.SimEvent;

/** Event ordering, export to JSON/CSV, and replay from a saved file. */
class RecordingReplayTest {

	@Test
	void eventsAndMessagesShareAStrictlyIncreasingSequence(@TempDir Path dir) throws Exception {
		RunRecord r = TestRuns.preset(ExperimentPreset.C_BREAKDOWN);
		long prev = 0;
		int prevTick = 0;
		for (SimEvent e : r.events()) {
			assertTrue(e.seq() > prev, "event seq increasing");
			assertTrue(e.tick() >= prevTick, "event ticks non-decreasing");
			assertEquals(r.runId(), e.runId());
			prev = e.seq();
			prevTick = e.tick();
		}
		long prevM = 0;
		for (MessageRecord m : r.messages()) {
			assertTrue(m.seq() > prevM);
			prevM = m.seq();
		}
		assertTrue(r.events().stream().noneMatch(e -> r.messages().stream().anyMatch(m -> m.seq() == e.seq())),
				"events and messages draw from one sequence without collisions");
	}

	@Test
	void savedRunReplaysWithoutReexecution(@TempDir Path dir) throws Exception {
		RunRecord r = TestRuns.preset(ExperimentPreset.D_URGENT);
		List<Path> files = RunIO.exportAll(r, dir);
		assertEquals(7, files.size());
		for (Path p : files) {
			assertTrue(Files.size(p) > 0, p + " written");
		}
		String header = Files.readAllLines(dir.resolve("metrics.csv")).get(0);
		assertTrue(header.startsWith("tick,collected_recyclable_kg"));
		assertEquals(r.metrics().size() + 1, Files.readAllLines(dir.resolve("metrics.csv")).size());

		RunRecord loaded = RunIO.loadJson(dir.resolve("run.json"));
		assertEquals(r.runId(), loaded.runId());
		assertEquals(r.scenario(), loaded.scenario());
		assertEquals(r.events().size(), loaded.events().size());
		assertEquals(r.messages().size(), loaded.messages().size());
		assertEquals(r.snapshots().size(), loaded.snapshots().size());
		assertEquals(r.metrics(), loaded.metrics());
		for (int t : new int[] { 0, 50, 80, 119 }) {
			assertEquals(r.snapshotAt(t).trucks(), loaded.snapshotAt(t).trucks(), "trucks at tick " + t);
			assertEquals(r.snapshotAt(t).neighbourhoods(), loaded.snapshotAt(t).neighbourhoods());
		}
		assertEquals(r.summary().collectedTotalKg(), loaded.summary().collectedTotalKg(), 1e-9);
		assertTrue(loaded.versions().get("madkit").startsWith("6."), "dependency versions recorded");
	}
}
