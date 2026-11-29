package lk.cleanlanka.mas.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.config.ScenarioLoader;
import lk.cleanlanka.mas.experiment.ExperimentRunner;
import lk.cleanlanka.mas.experiment.PatternAnalysis;
import lk.cleanlanka.mas.record.RunIO;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.RunSummary;

/**
 * Headless command line.
 *
 * <pre>
 *   --scenario &lt;bundled name or path&gt;   default: default-council.json
 *   --preset A|B|C|D|E|A+C|F           default: B (coordinated)
 *   --seed &lt;long&gt;                      overrides the scenario seed
 *   --compare &lt;PAIR&gt;|all                run a paired comparison (e.g. SENSITIVITY)
 *   --out &lt;dir&gt;                        default: runs
 * </pre>
 */
public final class HeadlessMain {

	private HeadlessMain() {
	}

	public static void main(String[] args) throws Exception {
		String scenario = "default-council.json";
		String preset = "B";
		Long seed = null;
		String compare = null;
		Path out = Path.of("runs");
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
			case "--scenario" -> scenario = args[++i];
			case "--preset", "--experiment" -> preset = args[++i];
			case "--seed" -> seed = Long.parseLong(args[++i]);
			case "--compare" -> compare = args[++i];
			case "--out" -> out = Path.of(args[++i]);
			case "--help", "-h" -> {
				usage();
				return;
			}
			default -> {
				System.err.println("Unknown argument: " + args[i]);
				usage();
				System.exit(2);
			}
			}
		}
		ScenarioConfig base = ScenarioLoader.load(scenario);
		if (seed != null) {
			base = base.withSeed(seed);
		}
		if (compare != null) {
			List<ExperimentPreset.Pair> pairs = new ArrayList<>();
			if (compare.equalsIgnoreCase("all")) {
				pairs.addAll(List.of(ExperimentPreset.Pair.values()));
			} else {
				pairs.add(ExperimentPreset.Pair.valueOf(compare.toUpperCase(Locale.ROOT)));
			}
			for (ExperimentPreset.Pair pair : pairs) {
				ExperimentRunner.PairResult pr = ExperimentRunner.runPairWithRecords(base, pair);
				Path dir = out.resolve("compare-" + pair.name() + "-seed" + base.seed());
				RunIO.exportAll(pr.left(), dir.resolve("left-" + pair.left.code.replace("+", "plus")));
				RunIO.exportAll(pr.right(), dir.resolve("right-" + pair.right.code.replace("+", "plus")));
				String text = pr.comparison().toText();
				Files.writeString(dir.resolve("comparison.txt"), text);
				System.out.println(text);
				System.out.println("Exported to " + dir.toAbsolutePath());
			}
			return;
		}
		ExperimentPreset p = parsePreset(preset);
		long t0 = System.nanoTime();
		RunRecord r = ExperimentRunner.run(base, p);
		long ms = (System.nanoTime() - t0) / 1_000_000;
		Path dir = out.resolve(r.runId());
		List<Path> files = RunIO.exportAll(r, dir);
		printSummary(r, ms);
		System.out.println("Exported " + files.size() + " files to " + dir.toAbsolutePath());
	}

	static ExperimentPreset parsePreset(String s) {
		for (ExperimentPreset p : ExperimentPreset.values()) {
			if (p.code.equalsIgnoreCase(s) || p.name().equalsIgnoreCase(s)) {
				return p;
			}
		}
		throw new IllegalArgumentException("Unknown preset " + s);
	}

	public static void printSummary(RunRecord r, long ms) {
		RunSummary s = r.summary();
		System.out.println("Run " + r.runId() + " (" + r.label() + ") in " + ms + " ms");
		System.out.println("  scenario     : " + r.scenario().name());
		System.out.println("  mode / seed  : " + s.mode() + " / " + s.seed() + ", ticks " + s.ticksSimulated());
		System.out.printf(Locale.ROOT, "  collected    : %.0f kg (R %.0f, W %.0f)%n", s.collectedTotalKg(),
				s.collectedRecyclableKg(), s.collectedResidualKg());
		System.out.println("  delivered    : " + fmt(s.deliveredByFacilityKg()));
		System.out.printf(Locale.ROOT, "  end state    : %.0f kg uncollected, %.0f kg on trucks%n",
				s.uncollectedAtEndKg(), s.onTrucksAtEndKg());
		System.out.printf(Locale.ROOT, "  overflow     : peak %.0f kg, exposure %.0f kg-min%n", s.peakOverflowKg(),
				s.overflowKgMinutes());
		System.out.printf(Locale.ROOT,
				"  requests     : %d opened, %d served (mean wait %.1f min, max %d), %d unserved, %d partial, "
						+ "%d outstanding at end%n",
				s.requestsOpened(), s.requestsServed(), s.meanWaitMin(), s.maxWaitMin(), s.requestsUnserved(),
				s.requestsPartial(), s.requestsOutstandingAtEnd());
		System.out.printf(Locale.ROOT, "  travel       : %.1f km %s%n", s.totalTravelKm(), fmt(s.travelKmByTruck()));
		System.out.println("  utilisation  : " + fmt(s.utilisationByTruck()));
		System.out.println("  queues       : peak " + s.peakQueueByFacility() + ", truck-minutes "
				+ s.queueMinutesByFacility());
		System.out.println("  messages     : " + s.messagesSent() + " sent, " + s.messagesSendFailed() + " failed, "
				+ s.messagesStale() + " stale, " + s.messagesExpired() + " expired");
		System.out.println("  truck x nbhd : " + s.collectionsByTruckAndNeighbourhood());
		if (!s.interruptedCollections().isEmpty()) {
			System.out.println("  interrupted  : " + s.interruptedCollections());
		}
		System.out.printf(Locale.ROOT, "  mass balance : max error %.6f kg, violations %d%n",
				s.maxMassBalanceErrorKg(), s.massBalanceViolations());
		for (PatternAnalysis.Finding f : PatternAnalysis.analyse(r)) {
			System.out.println("  pattern      : [" + (f.observed() ? "observed" : "not observed") + "] " + f.pattern()
					+ " - " + f.measure());
		}
	}

	private static String fmt(java.util.Map<String, Double> m) {
		StringBuilder sb = new StringBuilder("{");
		m.forEach((k, v) -> sb.append(String.format(Locale.ROOT, "%s=%.2f, ", k, v)));
		if (sb.length() > 1) {
			sb.setLength(sb.length() - 2);
		}
		return sb.append('}').toString();
	}

	private static void usage() {
		System.out.println("Usage: gradlew runHeadless --args=\"[--scenario default-council.json] [--preset B] "
				+ "[--seed 42] [--compare SENSITIVITY|all] [--out runs]\"");
		System.out.println("Presets: A, B, C, D, E, A+C, F. Pairs: " + List.of(ExperimentPreset.Pair.values()));
	}
}
