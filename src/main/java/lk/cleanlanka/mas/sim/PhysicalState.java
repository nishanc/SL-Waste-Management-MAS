package lk.cleanlanka.mas.sim;

import java.util.List;
import java.util.Map;

import lk.cleanlanka.mas.model.Load;
import lk.cleanlanka.mas.record.Snapshots.FacilitySnap;
import lk.cleanlanka.mas.record.Snapshots.LedgerSnap;
import lk.cleanlanka.mas.record.Snapshots.NeighbourhoodSnap;
import lk.cleanlanka.mas.record.Snapshots.TruckSnap;

/** Authoritative physical state at the end of a tick, handed by the environment to the recorder. */
public record PhysicalState(int tick, List<TruckSnap> trucks, List<NeighbourhoodSnap> neighbourhoods,
		List<FacilitySnap> facilities, LedgerSnap ledger, Load collectedCumulative,
		Map<String, Double> deliveredByFacility, Map<String, Double> utilisation, Map<String, Double> travelKm,
		int brokenTrucks) {
}
