package lk.cleanlanka.mas.experiment;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.sim.SimulationSession;

/** Runs experiment presets headless and builds paired comparisons. */
public final class ExperimentRunner {

	private ExperimentRunner() {
	}

	public static RunRecord run(ScenarioConfig base, ExperimentPreset preset) {
		return SimulationSession.runHeadless(preset.apply(base), preset.code + "_" + preset.name());
	}

	/** Runs both sides of a pair (sequentially, each in its own MaDKit kernel) and compares them. */
	public static PairedComparison runPair(ScenarioConfig base, ExperimentPreset.Pair pair) {
		RunRecord left = run(base, pair.left);
		RunRecord right = run(base, pair.right);
		return PairedComparison.compare(pair.label(), left, right,
				PairedComparison.configDifferences(pair.left, pair.right), pair == ExperimentPreset.Pair.SENSITIVITY);
	}

	/** Result holder used by the dashboard (keeps both records for charts). */
	public record PairResult(ExperimentPreset.Pair pair, RunRecord left, RunRecord right, PairedComparison comparison) {
	}

	public static PairResult runPairWithRecords(ScenarioConfig base, ExperimentPreset.Pair pair) {
		RunRecord left = run(base, pair.left);
		RunRecord right = run(base, pair.right);
		return new PairResult(pair, left, right, PairedComparison.compare(pair.label(), left, right,
				PairedComparison.configDifferences(pair.left, pair.right), pair == ExperimentPreset.Pair.SENSITIVITY));
	}
}
