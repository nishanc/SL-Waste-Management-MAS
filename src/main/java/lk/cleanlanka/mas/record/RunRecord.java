package lk.cleanlanka.mas.record;

import java.util.List;
import java.util.Map;

import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;

/**
 * Everything saved for one run: configuration and seed, dependency and application
 * versions, the external workload, ordered domain events, the actual message trace,
 * metric series, per-tick state snapshots (sufficient for replay without re-executing
 * decisions), the request lifecycle table and a summary.
 */
public record RunRecord(int formatVersion, String runId, String label, String createdAt,
		Map<String, String> versions, ScenarioConfig scenario, Map<String, List<double[]>> workload,
		List<SimEvent> events, List<MessageRecord> messages, List<MetricSample> metrics,
		List<WorldSnapshot> snapshots, List<Map<String, Object>> requests, RunSummary summary) {

	public static final int FORMAT_VERSION = 1;

	public WorldSnapshot snapshotAt(int tick) {
		WorldSnapshot best = null;
		for (WorldSnapshot s : snapshots) {
			if (s.tick() <= tick) {
				best = s;
			} else {
				break;
			}
		}
		return best;
	}

	public int lastTick() {
		return snapshots.isEmpty() ? -1 : snapshots.get(snapshots.size() - 1).tick();
	}
}
