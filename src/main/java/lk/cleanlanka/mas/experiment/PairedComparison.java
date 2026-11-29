package lk.cleanlanka.mas.experiment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.RunSummary;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.NeighbourhoodSnap;
import lk.cleanlanka.mas.record.Snapshots.TruckSnap;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;

/**
 * Compares two runs that share the same base scenario, seed and external workload.
 */
public record PairedComparison(String title, String leftLabel, String rightLabel, List<String> configDifferences,
		boolean sameWorkload, List<MetricRow> metrics, int firstDivergenceTick, List<String> serviceOrderDifferences,
		Map<String, Map<String, int[]>> collectionMatrix, Map<String, String> routeDifferences,
		List<PatternAnalysis.Finding> leftPatterns, List<PatternAnalysis.Finding> rightPatterns, String caveat) {

	public record MetricRow(String metric, String unit, double left, double right, boolean lowerIsBetter) {
		public double delta() {
			return right - left;
		}
	}

	public static final String SENSITIVITY_CAVEAT = "Divergence between these runs shows that this system is "
			+ "sensitive to a small change in initial conditions (one truck available one tick later). Divergence "
			+ "alone does not prove mathematical chaos or a strict butterfly effect: the system is discrete and "
			+ "finite, and no Lyapunov exponent or long-run separation rate was measured.";

	public static PairedComparison compare(String title, RunRecord left, RunRecord right, List<String> configDiffs,
			boolean sensitivity) {
		RunSummary a = left.summary();
		RunSummary b = right.summary();
		List<MetricRow> rows = new ArrayList<>();
		rows.add(new MetricRow("Collected (total)", "kg", a.collectedTotalKg(), b.collectedTotalKg(), false));
		rows.add(new MetricRow("Collected recyclable", "kg", a.collectedRecyclableKg(), b.collectedRecyclableKg(),
				false));
		rows.add(new MetricRow("Collected residual", "kg", a.collectedResidualKg(), b.collectedResidualKg(), false));
		Set<String> facilities = new TreeSet<>(a.deliveredByFacilityKg().keySet());
		facilities.addAll(b.deliveredByFacilityKg().keySet());
		for (String f : facilities) {
			rows.add(new MetricRow("Delivered to " + f, "kg", a.deliveredByFacilityKg().getOrDefault(f, 0.0),
					b.deliveredByFacilityKg().getOrDefault(f, 0.0), false));
		}
		rows.add(new MetricRow("Uncollected at end", "kg", a.uncollectedAtEndKg(), b.uncollectedAtEndKg(), true));
		rows.add(new MetricRow("On trucks at end", "kg", a.onTrucksAtEndKg(), b.onTrucksAtEndKg(), true));
		rows.add(new MetricRow("Peak overflow", "kg", a.peakOverflowKg(), b.peakOverflowKg(), true));
		rows.add(new MetricRow("Overflow exposure", "kg-min", a.overflowKgMinutes(), b.overflowKgMinutes(), true));
		rows.add(new MetricRow("Requests served", "count", a.requestsServed(), b.requestsServed(), false));
		rows.add(new MetricRow("Mean wait (served)", "min", a.meanWaitMin(), b.meanWaitMin(), true));
		rows.add(new MetricRow("Max wait (served)", "min", a.maxWaitMin(), b.maxWaitMin(), true));
		rows.add(new MetricRow("Unserved requests", "count", a.requestsUnserved(), b.requestsUnserved(), true));
		rows.add(new MetricRow("Outstanding at end", "count", a.requestsOutstandingAtEnd(),
				b.requestsOutstandingAtEnd(), true));
		rows.add(new MetricRow("Travel distance", "km", a.totalTravelKm(), b.totalTravelKm(), true));
		rows.add(new MetricRow("Mean truck utilisation", "%", 100 * a.meanUtilisation(), 100 * b.meanUtilisation(),
				false));
		for (String f : facilities) {
			rows.add(new MetricRow("Peak queue " + f, "trucks", a.peakQueueByFacility().getOrDefault(f, 0),
					b.peakQueueByFacility().getOrDefault(f, 0), true));
		}
		rows.add(new MetricRow("ACL messages sent", "count", a.messagesSent(), b.messagesSent(), true));

		Map<String, Map<String, int[]>> matrix = new TreeMap<>();
		Set<String> trucks = new TreeSet<>(a.collectionsByTruckAndNeighbourhood().keySet());
		trucks.addAll(b.collectionsByTruckAndNeighbourhood().keySet());
		left.scenario().trucks().forEach(t -> trucks.add(t.id()));
		for (String t : trucks) {
			Map<String, int[]> row = new TreeMap<>();
			left.scenario().neighbourhoods().forEach(n -> row.put(n.id(), new int[] {
					a.collectionsByTruckAndNeighbourhood().getOrDefault(t, Map.of()).getOrDefault(n.id(), 0),
					b.collectionsByTruckAndNeighbourhood().getOrDefault(t, Map.of()).getOrDefault(n.id(), 0) }));
			matrix.put(t, row);
		}

		Map<String, String> routes = new TreeMap<>();
		for (String t : trucks) {
			List<String> ra = a.routes().getOrDefault(t, List.of());
			List<String> rb = b.routes().getOrDefault(t, List.of());
			int i = 0;
			while (i < Math.min(ra.size(), rb.size()) && ra.get(i).equals(rb.get(i))) {
				i++;
			}
			if (i == ra.size() && i == rb.size()) {
				routes.put(t, "identical (" + ra.size() + " arrivals)");
			} else {
				routes.put(t, "diverges at arrival #" + (i + 1) + ": " + (i < ra.size() ? ra.get(i) : "-") + " vs "
						+ (i < rb.size() ? rb.get(i) : "-"));
			}
		}
		return new PairedComparison(title, left.label(), right.label(), configDiffs,
				Objects.equals(left.workload().keySet(), right.workload().keySet()) && sameWorkload(left, right), rows,
				firstDivergence(left, right), serviceOrderDifferences(left, right), matrix, routes,
				PatternAnalysis.analyse(left), PatternAnalysis.analyse(right),
				sensitivity ? SENSITIVITY_CAVEAT : "Outcome differences come from the stated configuration "
						+ "difference; both runs share the same seed and external workload.");
	}

	static boolean sameWorkload(RunRecord a, RunRecord b) {
		for (String n : a.workload().keySet()) {
			List<double[]> x = a.workload().get(n);
			List<double[]> y = b.workload().get(n);
			if (y == null || x.size() != y.size()) {
				return false;
			}
			for (int i = 0; i < x.size(); i++) {
				if (x.get(i)[0] != y.get(i)[0] || x.get(i)[1] != y.get(i)[1]) {
					return false;
				}
			}
		}
		return true;
	}

	/** First tick at which truck states or neighbourhood stocks differ; -1 if never. */
	public static int firstDivergence(RunRecord a, RunRecord b) {
		int n = Math.min(a.snapshots().size(), b.snapshots().size());
		for (int i = 0; i < n; i++) {
			WorldSnapshot x = a.snapshots().get(i);
			WorldSnapshot y = b.snapshots().get(i);
			for (int k = 0; k < Math.min(x.trucks().size(), y.trucks().size()); k++) {
				TruckSnap p = x.trucks().get(k);
				TruckSnap q = y.trucks().get(k);
				if (!p.status().equals(q.status()) || Math.abs(p.x() - q.x()) > 1e-9 || Math.abs(p.y() - q.y()) > 1e-9
						|| Math.abs(p.recyclableKg() - q.recyclableKg()) > 1e-6
						|| Math.abs(p.residualKg() - q.residualKg()) > 1e-6) {
					return x.tick();
				}
			}
			for (int k = 0; k < Math.min(x.neighbourhoods().size(), y.neighbourhoods().size()); k++) {
				NeighbourhoodSnap p = x.neighbourhoods().get(k);
				NeighbourhoodSnap q = y.neighbourhoods().get(k);
				if (Math.abs(p.recyclableKg() - q.recyclableKg()) > 1e-6
						|| Math.abs(p.residualKg() - q.residualKg()) > 1e-6) {
					return x.tick();
				}
			}
		}
		return a.snapshots().size() == b.snapshots().size() ? -1 : n;
	}

	/** Per neighbourhood, the ordered list of trucks that served it, where the two runs differ. */
	static List<String> serviceOrderDifferences(RunRecord a, RunRecord b) {
		Map<String, List<String>> sa = serviceOrder(a.events());
		Map<String, List<String>> sb = serviceOrder(b.events());
		Set<String> ns = new TreeSet<>(sa.keySet());
		ns.addAll(sb.keySet());
		List<String> out = new ArrayList<>();
		for (String n : ns) {
			List<String> x = sa.getOrDefault(n, List.of());
			List<String> y = sb.getOrDefault(n, List.of());
			if (!x.equals(y)) {
				out.add(n + ": " + x + "  vs  " + y);
			}
		}
		return out;
	}

	static Map<String, List<String>> serviceOrder(List<SimEvent> events) {
		Map<String, List<String>> m = new LinkedHashMap<>();
		for (SimEvent e : events) {
			if (e.type() == EventType.LOADING_STARTED) {
				m.computeIfAbsent(e.entities().get(1), k -> new ArrayList<>()).add(e.entities().get(0) + "@t" + e.tick());
			}
		}
		return m;
	}

	/** Plain-text report (used by the CLI and saved next to exported runs). */
	public String toText() {
		StringBuilder sb = new StringBuilder();
		sb.append("=== ").append(title).append(" ===\n");
		sb.append("Left : ").append(leftLabel).append('\n');
		sb.append("Right: ").append(rightLabel).append('\n');
		sb.append("Configuration differences: ").append(configDifferences.isEmpty() ? "none" : configDifferences)
				.append('\n');
		sb.append("Identical external workload: ").append(sameWorkload).append('\n');
		sb.append(String.format(Locale.ROOT, "%-28s %8s %12s %12s %12s%n", "Metric", "Unit", "Left", "Right",
				"Delta"));
		for (MetricRow r : metrics) {
			sb.append(String.format(Locale.ROOT, "%-28s %8s %12.1f %12.1f %+12.1f%n", r.metric(), r.unit(), r.left(),
					r.right(), r.delta()));
		}
		sb.append("First divergence tick: ").append(firstDivergenceTick < 0 ? "none (identical trajectories)"
				: firstDivergenceTick).append('\n');
		sb.append("Service-order differences (truck@tick per neighbourhood):\n");
		if (serviceOrderDifferences.isEmpty()) {
			sb.append("  none\n");
		}
		serviceOrderDifferences.forEach(s -> sb.append("  ").append(s).append('\n'));
		sb.append("Truck x neighbourhood collections (left/right):\n");
		collectionMatrix.forEach((t, row) -> {
			sb.append("  ").append(t).append(": ");
			row.forEach((n, v) -> sb.append(n).append(' ').append(v[0]).append('/').append(v[1]).append("  "));
			sb.append('\n');
		});
		sb.append("Routes:\n");
		routeDifferences.forEach((t, s) -> sb.append("  ").append(t).append(": ").append(s).append('\n'));
		sb.append("Candidate patterns (left):\n");
		leftPatterns.forEach(f -> sb.append("  [").append(f.observed() ? "observed" : "not observed").append("] ")
				.append(f.pattern()).append(" - ").append(f.measure()).append('\n'));
		sb.append("Candidate patterns (right):\n");
		rightPatterns.forEach(f -> sb.append("  [").append(f.observed() ? "observed" : "not observed").append("] ")
				.append(f.pattern()).append(" - ").append(f.measure()).append('\n'));
		sb.append("Note: ").append(caveat).append('\n');
		return sb.toString();
	}

	public static List<String> configDifferences(ExperimentPreset left, ExperimentPreset right) {
		List<String> l = new ArrayList<>();
		l.add(left.code + ": " + left.description);
		l.add(right.code + ": " + right.description);
		return l;
	}
}
