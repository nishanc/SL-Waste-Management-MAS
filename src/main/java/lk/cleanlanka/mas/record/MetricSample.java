package lk.cleanlanka.mas.record;

import java.util.Map;

/**
 * Metrics at the end of one tick. Definitions are in docs/METRICS.md. Cumulative fields
 * are totals since tick 0; others are instantaneous values at the end of the tick.
 */
public record MetricSample(
		int tick,
		/** Cumulative kg loaded onto trucks, by type. */
		double collectedRecyclableKg, double collectedResidualKg,
		/** Cumulative kg received by each facility (delivery, not proof of recycling). */
		Map<String, Double> deliveredByFacilityKg,
		/** Waste currently held in neighbourhood storage, by type. */
		double uncollectedRecyclableKg, double uncollectedResidualKg,
		/** Waste currently on trucks (including broken trucks). */
		double onTrucksKg,
		/** Sum over neighbourhoods of max(0, stock - storage capacity); a subset of uncollected. */
		double overflowKg, int overflowingNeighbourhoods, double cumulativeOverflowKgMinutes,
		/** Requests open (not yet in service) and the age of the oldest one. */
		int outstandingRequests, int oldestOutstandingAgeMin,
		int servedRequests, double meanWaitMin, int maxWaitMin, int unservedRequests, int partialCollections,
		Map<String, Double> travelKmByTruck, double totalTravelKm,
		Map<String, Double> utilisationByTruck,
		Map<String, Integer> facilityQueue, Map<String, Integer> facilityUnloading,
		long messagesSent, int brokenTrucks,
		/** initial + generated + added - (neighbourhoods + trucks + facility receipts), kg. */
		double massBalanceErrorKg) {

	public double collectedTotalKg() {
		return collectedRecyclableKg + collectedResidualKg;
	}

	public double uncollectedTotalKg() {
		return uncollectedRecyclableKg + uncollectedResidualKg;
	}

	public int totalQueue() {
		return facilityQueue.values().stream().mapToInt(Integer::intValue).sum();
	}

	public double deliveredTotalKg() {
		return deliveredByFacilityKg.values().stream().mapToDouble(Double::doubleValue).sum();
	}
}
