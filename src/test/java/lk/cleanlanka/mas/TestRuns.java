package lk.cleanlanka.mas;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.config.ScenarioLoader;
import lk.cleanlanka.mas.experiment.ExperimentRunner;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.SimEvent.EventType;

/** Shared, cached headless runs (each preset is simulated once per test JVM). */
public final class TestRuns {

	private static final Map<ExperimentPreset, RunRecord> CACHE = new ConcurrentHashMap<>();

	private TestRuns() {
	}

	public static ScenarioConfig base() {
		return ScenarioLoader.loadDefault();
	}

	public static synchronized RunRecord preset(ExperimentPreset p) {
		return CACHE.computeIfAbsent(p, k -> ExperimentRunner.run(base(), k));
	}

	public static List<SimEvent> events(RunRecord r, EventType t) {
		return r.events().stream().filter(e -> e.type() == t).toList();
	}

	public static List<MessageRecord> messages(RunRecord r, Predicate<MessageRecord> p) {
		return r.messages().stream().filter(p).toList();
	}
}
