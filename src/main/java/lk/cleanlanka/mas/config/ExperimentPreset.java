package lk.cleanlanka.mas.config;

import java.util.List;

import lk.cleanlanka.mas.config.ScenarioConfig.DisruptionConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.Mode;

/**
 * Reproducible experiment presets. Each preset is derived from the same base scenario
 * (same seed, resources and external workload) and changes only what its description says.
 */
public enum ExperimentPreset {

	A_FIXED_PLAN("A", "Fixed-plan baseline",
			"Trucks follow the documented fixed cyclic routes; no bidding, no reassignment."),
	B_COORDINATED("B", "Coordinated MAS",
			"Neighbourhoods tender collections; trucks bid; facilities negotiate unloading slots."),
	C_BREAKDOWN("C", "Breakdown recovery",
			"Coordinated MAS; truck T2 breaks down at tick 80 (while loading at N1, with N2 queued) and is repaired after 30 minutes."),
	D_URGENT("D", "Urgent collection",
			"Coordinated MAS; at tick 50 N3 receives +400 kg recyclable / +600 kg residual and becomes URGENT."),
	E_PERTURBATION("E", "Sensitivity to initial conditions",
			"Clone of B; truck T1 becomes available one tick later (tick 1 instead of tick 0). Nothing else changes."),
	A_FIXED_PLAN_BREAKDOWN("A+C", "Fixed plan with the same breakdown",
			"Fixed-plan baseline with the breakdown of preset C (T2 at tick 80, 30 min repair)."),
	F_FACILITY_DISRUPTION("F", "Facility disruption",
			"Coordinated MAS; the residual facility drops to 1 unloading bay from tick 30 for 40 minutes.");

	public static final int BREAKDOWN_TICK = 80;
	public static final String BREAKDOWN_TRUCK = "T2";
	public static final int BREAKDOWN_REPAIR = 30;
	public static final int URGENT_TICK = 50;
	public static final String URGENT_TARGET = "N3";
	public static final String PERTURBED_TRUCK = "T1";

	public final String code;
	public final String title;
	public final String description;

	ExperimentPreset(String code, String title, String description) {
		this.code = code;
		this.title = title;
		this.description = description;
	}

	/** Derives the preset scenario from a base scenario (disruptions of the base are dropped). */
	public ScenarioConfig apply(ScenarioConfig base) {
		ScenarioConfig c = base.withDisruptions(List.of()).withMode(Mode.COORDINATED);
		c = switch (this) {
		case A_FIXED_PLAN -> c.withMode(Mode.FIXED_PLAN);
		case B_COORDINATED -> c;
		case C_BREAKDOWN -> c.plusDisruption(
				DisruptionConfig.breakdown(BREAKDOWN_TICK, BREAKDOWN_TRUCK, BREAKDOWN_REPAIR));
		case D_URGENT -> c.plusDisruption(DisruptionConfig.urgent(URGENT_TICK, URGENT_TARGET, 400, 600));
		case E_PERTURBATION -> c.withTruck(PERTURBED_TRUCK,
				t -> t.withAvailableFromTick(t.availableFromTick() + 1));
		case A_FIXED_PLAN_BREAKDOWN -> c.withMode(Mode.FIXED_PLAN)
				.plusDisruption(DisruptionConfig.breakdown(BREAKDOWN_TICK, BREAKDOWN_TRUCK, BREAKDOWN_REPAIR));
		case F_FACILITY_DISRUPTION -> c.plusDisruption(DisruptionConfig.facilityBays(30, "WF", 1, 40));
		};
		c = c.withName(base.name() + " / " + code + " " + title, description);
		c.validate();
		return c;
	}

	public String label() {
		return code + " - " + title;
	}

	@Override
	public String toString() {
		return label();
	}

	/** Paired comparisons offered in the dashboard and the CLI. */
	public enum Pair {
		BASELINE_VS_COORDINATED(A_FIXED_PLAN, B_COORDINATED),
		COORDINATED_VS_BREAKDOWN(B_COORDINATED, C_BREAKDOWN),
		BREAKDOWN_FIXED_VS_COORDINATED(A_FIXED_PLAN_BREAKDOWN, C_BREAKDOWN),
		COORDINATED_VS_URGENT(B_COORDINATED, D_URGENT),
		SENSITIVITY(B_COORDINATED, E_PERTURBATION),
		COORDINATED_VS_FACILITY(B_COORDINATED, F_FACILITY_DISRUPTION);

		public final ExperimentPreset left;
		public final ExperimentPreset right;

		Pair(ExperimentPreset left, ExperimentPreset right) {
			this.left = left;
			this.right = right;
		}

		public String label() {
			return this == SENSITIVITY ? "Sensitivity to initial conditions (B vs E)"
					: left.code + " vs " + right.code + ": " + left.title + " vs " + right.title;
		}

		@Override
		public String toString() {
			return label();
		}
	}
}
