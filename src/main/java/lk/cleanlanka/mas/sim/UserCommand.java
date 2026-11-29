package lk.cleanlanka.mas.sim;

/**
 * Commands submitted by the dashboard (or by scenario disruptions). They are queued and
 * applied by the environment at the start of the next tick ({@link Phase#ENV_BEGIN}), which
 * is a safe boundary: no agent is executing and no physical action is half-applied.
 */
public sealed interface UserCommand {

	String origin();

	String describe();

	record Breakdown(String truckId, int repairMinutes, String origin) implements UserCommand {
		public String describe() {
			return "Breakdown of " + truckId + " (repair " + repairMinutes + " min)";
		}
	}

	record RepairNow(String truckId, String origin) implements UserCommand {
		public String describe() {
			return "Immediate repair of " + truckId;
		}
	}

	record UrgentRequest(String neighbourhoodId, double recyclableKg, double residualKg, String origin)
			implements UserCommand {
		public String describe() {
			return String.format(java.util.Locale.ROOT, "Urgent request at %s (+R %.0f kg, +W %.0f kg)",
					neighbourhoodId, recyclableKg, residualKg);
		}
	}

	record FacilityBays(String facilityId, int bays, int durationMinutes, String origin) implements UserCommand {
		public String describe() {
			return "Facility " + facilityId + " bays -> " + bays + " for " + durationMinutes + " min";
		}
	}
}
