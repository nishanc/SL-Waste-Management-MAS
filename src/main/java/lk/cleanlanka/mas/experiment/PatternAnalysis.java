package lk.cleanlanka.mas.experiment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.RunSummary;

/**
 * Looks for candidate emergent patterns in a recorded run using explicit, fixed
 * thresholds. Nothing is scripted: each finding is computed from the trace and reported as
 * "observed" only if the measured value crosses the stated threshold. A positive finding
 * is evidence of a pattern in this run, not proof of emergence in general.
 */
public final class PatternAnalysis {

	private PatternAnalysis() {
	}

	public record Finding(String pattern, boolean observed, String measure, String evidence) {
	}

	public static final double PARTNERSHIP_SHARE = 0.75;
	public static final int PARTNERSHIP_MIN_VISITS = 3;
	public static final double CONCENTRATION_GINI = 0.30;
	public static final int CONGESTION_PEAK_QUEUE = 2;
	public static final int CONGESTION_QUEUE_MINUTES = 10;

	public static List<Finding> analyse(RunRecord r) {
		RunSummary s = r.summary();
		List<Finding> out = new ArrayList<>();

		// 1. Repeated service partnerships: a neighbourhood mostly served by one truck.
		Map<String, Map<String, Integer>> byNeighbourhood = new TreeMap<>();
		s.collectionsByTruckAndNeighbourhood().forEach((truck, m) -> m.forEach((n, c) -> byNeighbourhood
				.computeIfAbsent(n, k -> new TreeMap<>()).merge(truck, c, Integer::sum)));
		List<String> partners = new ArrayList<>();
		List<String> measures = new ArrayList<>();
		byNeighbourhood.forEach((n, m) -> {
			int total = m.values().stream().mapToInt(Integer::intValue).sum();
			var top = m.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
			double share = (double) top.getValue() / total;
			measures.add(String.format(Locale.ROOT, "%s: %s %d/%d", n, top.getKey(), top.getValue(), total));
			if (total >= PARTNERSHIP_MIN_VISITS && share >= PARTNERSHIP_SHARE) {
				partners.add(n + "-" + top.getKey());
			}
		});
		out.add(new Finding("Repeated service partnerships", !partners.isEmpty(),
				"top-truck share of visits per neighbourhood (" + String.join("; ", measures) + ")",
				partners.isEmpty() ? "no neighbourhood had >= " + PARTNERSHIP_MIN_VISITS + " visits with a top-truck"
						+ " share >= " + PARTNERSHIP_SHARE
						: "pairs: " + partners + " (threshold share >= " + PARTNERSHIP_SHARE + ", visits >= "
								+ PARTNERSHIP_MIN_VISITS + ")"));

		// 2. Workload concentration: Gini coefficient of kg collected per truck.
		Map<String, Double> kgPerTruck = new TreeMap<>();
		r.scenario().trucks().forEach(t -> kgPerTruck.put(t.id(), 0.0));
		s.kgByTruckAndNeighbourhood().forEach((t, m) -> kgPerTruck.put(t,
				m.values().stream().mapToDouble(Double::doubleValue).sum()));
		double gini = gini(kgPerTruck.values().stream().mapToDouble(Double::doubleValue).toArray());
		out.add(new Finding("Workload concentration", gini >= CONCENTRATION_GINI,
				String.format(Locale.ROOT, "Gini of kg collected per truck = %.2f %s", gini, fmt(kgPerTruck)),
				gini >= CONCENTRATION_GINI ? "collection workload is unevenly spread (Gini >= " + CONCENTRATION_GINI
						+ ")" : "workload spread is fairly even (Gini < " + CONCENTRATION_GINI + ")"));

		// 3. Facility congestion.
		List<String> congested = new ArrayList<>();
		s.peakQueueByFacility().forEach((f, q) -> {
			int minutes = s.queueMinutesByFacility().getOrDefault(f, 0);
			if (q >= CONGESTION_PEAK_QUEUE || minutes >= CONGESTION_QUEUE_MINUTES) {
				congested.add(f + " (peak " + q + ", " + minutes + " truck-min queued)");
			}
		});
		out.add(new Finding("Facility congestion", !congested.isEmpty(),
				"peak queue " + s.peakQueueByFacility() + ", queued truck-minutes " + s.queueMinutesByFacility(),
				congested.isEmpty() ? "no facility reached peak queue >= " + CONGESTION_PEAK_QUEUE + " or >= "
						+ CONGESTION_QUEUE_MINUTES + " truck-minutes queued" : "congestion at " + congested));
		return out;
	}

	private static String fmt(Map<String, Double> m) {
		StringBuilder sb = new StringBuilder("(");
		m.forEach((k, v) -> sb.append(String.format(Locale.ROOT, "%s %.0f kg, ", k, v)));
		if (sb.length() > 1) {
			sb.setLength(sb.length() - 2);
		}
		return sb.append(')').toString();
	}

	static double gini(double[] values) {
		if (values.length == 0) {
			return 0;
		}
		double[] v = values.clone();
		Arrays.sort(v);
		double sum = Arrays.stream(v).sum();
		if (sum <= 0) {
			return 0;
		}
		double cum = 0;
		for (int i = 0; i < v.length; i++) {
			cum += (i + 1) * v[i];
		}
		return (2 * cum) / (v.length * sum) - (v.length + 1.0) / v.length;
	}
}
