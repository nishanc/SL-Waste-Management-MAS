package lk.cleanlanka.mas.record;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.SimEvent.EventType;

/**
 * End-of-run summary computed purely from the recorded events, messages, metrics and
 * request table. Definitions: docs/METRICS.md.
 */
public record RunSummary(
		String mode, long seed, int durationMinutes, int ticksSimulated,
		double collectedRecyclableKg, double collectedResidualKg, Map<String, Double> deliveredByFacilityKg,
		double uncollectedAtEndKg, double onTrucksAtEndKg,
		double peakOverflowKg, double overflowKgMinutes, int overflowNeighbourhoodMinutes,
		int requestsOpened, int requestsServed, double meanWaitMin, double medianWaitMin, int maxWaitMin,
		int requestsUnserved, int requestsPartial, int requestsOutstandingAtEnd, int oldestOutstandingAgeAtEndMin,
		double totalTravelKm, Map<String, Double> travelKmByTruck, Map<String, Double> utilisationByTruck,
		double meanUtilisation, Map<String, Integer> peakQueueByFacility, Map<String, Integer> queueMinutesByFacility,
		long messagesSent, long messagesSendFailed, long messagesStale, long messagesExpired,
		Map<String, Map<String, Integer>> collectionsByTruckAndNeighbourhood,
		Map<String, Map<String, Double>> kgByTruckAndNeighbourhood,
		List<String> assignments, Map<String, List<String>> routes,
		List<String> interruptedCollections, double maxMassBalanceErrorKg, int massBalanceViolations) {

	public static RunSummary compute(String mode, long seed, int duration, List<SimEvent> events,
			List<MessageRecord> messages, List<MetricSample> metrics, List<Map<String, Object>> requests) {
		MetricSample last = metrics.isEmpty() ? null : metrics.get(metrics.size() - 1);
		double peakOverflow = 0;
		int overflowNM = 0;
		Map<String, Integer> peakQueue = new TreeMap<>();
		Map<String, Integer> queueMinutes = new TreeMap<>();
		double maxErr = 0;
		for (MetricSample m : metrics) {
			peakOverflow = Math.max(peakOverflow, m.overflowKg());
			overflowNM += m.overflowingNeighbourhoods();
			m.facilityQueue().forEach((k, v) -> {
				peakQueue.merge(k, v, Math::max);
				queueMinutes.merge(k, v, Integer::sum);
			});
			maxErr = Math.max(maxErr, m.massBalanceErrorKg());
		}
		List<Integer> waits = new ArrayList<>();
		int unserved = 0;
		int partial = 0;
		int outstanding = 0;
		int oldest = 0;
		int end = last == null ? 0 : last.tick();
		for (Map<String, Object> r : requests) {
			int opened = ((Number) r.get("openedTick")).intValue();
			int start = ((Number) r.get("serviceStartTick")).intValue();
			String st = String.valueOf(r.get("status"));
			if (start >= 0) {
				waits.add(start - opened);
			}
			if ("UNSERVED".equals(st)) {
				unserved++;
			}
			if ("PARTIAL".equals(st)) {
				partial++;
			}
			if ("OUTSTANDING_AT_END".equals(st)) {
				outstanding++;
				oldest = Math.max(oldest, end - opened);
			}
		}
		Collections.sort(waits);
		double mean = waits.isEmpty() ? 0 : waits.stream().mapToInt(Integer::intValue).average().orElse(0);
		double median = waits.isEmpty() ? 0
				: waits.size() % 2 == 1 ? waits.get(waits.size() / 2)
						: (waits.get(waits.size() / 2 - 1) + waits.get(waits.size() / 2)) / 2.0;
		int maxWait = waits.isEmpty() ? 0 : waits.get(waits.size() - 1);

		long sent = 0;
		long failed = 0;
		long stale = 0;
		long expired = 0;
		for (MessageRecord m : messages) {
			switch (m.status()) {
			case SENT -> sent++;
			case SEND_FAILED -> failed++;
			case STALE -> stale++;
			case EXPIRED -> expired++;
			default -> {
			}
			}
		}
		Map<String, Map<String, Integer>> counts = new TreeMap<>();
		Map<String, Map<String, Double>> kgs = new TreeMap<>();
		List<String> assignments = new ArrayList<>();
		Map<String, List<String>> routes = new TreeMap<>();
		List<String> interrupted = new ArrayList<>();
		for (SimEvent e : events) {
			if (e.type() == EventType.LOADING_FINISHED || e.type() == EventType.LOADING_INTERRUPTED) {
				String truck = e.entities().get(0);
				String n = e.entities().get(1);
				double kg = num(e.details().get("collectedRecyclableKg")) + num(e.details().get("collectedResidualKg"));
				counts.computeIfAbsent(truck, k -> new TreeMap<>()).merge(n, 1, Integer::sum);
				kgs.computeIfAbsent(truck, k -> new TreeMap<>()).merge(n, kg, Double::sum);
				if (e.type() == EventType.LOADING_INTERRUPTED) {
					interrupted.add(String.format(java.util.Locale.ROOT,
							"t%d %s at %s: collected %.0f kg, left %.0f kg uncollected", e.tick(), truck, n, kg,
							num(e.details().get("leftRecyclableKg")) + num(e.details().get("leftResidualKg"))));
				}
			} else if (e.type() == EventType.ASSIGNMENT_CONFIRMED) {
				assignments.add("t" + e.tick() + " " + e.details().get("request") + " -> " + e.entities().get(1));
			} else if (e.type() == EventType.TRUCK_ARRIVED) {
				routes.computeIfAbsent(e.entities().get(0), k -> new ArrayList<>()).add(e.entities().get(1) + "@" + e.tick());
			}
		}
		Map<String, Double> util = last == null ? Map.of() : last.utilisationByTruck();
		double meanUtil = util.values().stream().mapToDouble(Double::doubleValue).average().orElse(0);
		int violations = (int) events.stream().filter(e -> e.type() == EventType.MASS_BALANCE_VIOLATION).count();
		return new RunSummary(mode, seed, duration, metrics.size(),
				last == null ? 0 : last.collectedRecyclableKg(), last == null ? 0 : last.collectedResidualKg(),
				last == null ? Map.of() : new LinkedHashMap<>(last.deliveredByFacilityKg()),
				last == null ? 0 : last.uncollectedTotalKg(), last == null ? 0 : last.onTrucksKg(), peakOverflow,
				last == null ? 0 : last.cumulativeOverflowKgMinutes(), overflowNM, requests.size(), waits.size(), mean,
				median, maxWait, unserved, partial, outstanding, oldest, last == null ? 0 : last.totalTravelKm(),
				last == null ? Map.of() : new TreeMap<>(last.travelKmByTruck()), new TreeMap<>(util), meanUtil,
				peakQueue, queueMinutes, sent, failed, stale, expired, counts, kgs, assignments, routes, interrupted,
				maxErr, violations);
	}

	private static double num(Object o) {
		return o instanceof Number n ? n.doubleValue() : 0;
	}

	public double collectedTotalKg() {
		return collectedRecyclableKg + collectedResidualKg;
	}

	/** Count of message records with the given status (convenience for tests). */
	public static long count(List<MessageRecord> messages, Status s) {
		return messages.stream().filter(m -> m.status() == s).count();
	}
}
