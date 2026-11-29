package lk.cleanlanka.mas.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import lk.cleanlanka.mas.config.ScenarioConfig.GenerationConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.NeighbourhoodConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.Peak;
import lk.cleanlanka.mas.model.Load;

/**
 * External waste-generation workload, computed up front from the scenario seed. Each
 * neighbourhood draws from its own {@link SplittableRandom} stream derived from the seed
 * and the neighbourhood index. No agent touches these streams, so agent decisions cannot
 * change future generation, and two runs with the same seed and neighbourhoods share an
 * identical workload even if trucks, protocol or disruptions differ.
 */
public final class WorkloadPlan {

	private static final long SALT = 0x9E3779B97F4A7C15L;

	private final List<String> neighbourhoodIds;
	private final double[][] recyclable; // [neighbourhood][tick]
	private final double[][] residual;

	private WorkloadPlan(List<String> ids, double[][] r, double[][] s) {
		this.neighbourhoodIds = List.copyOf(ids);
		this.recyclable = r;
		this.residual = s;
	}

	public static WorkloadPlan generate(ScenarioConfig cfg) {
		int n = cfg.neighbourhoods().size();
		int ticks = cfg.durationMinutes();
		double[][] r = new double[n][ticks];
		double[][] s = new double[n][ticks];
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			NeighbourhoodConfig nc = cfg.neighbourhoods().get(i);
			ids.add(nc.id());
			SplittableRandom rng = new SplittableRandom(mix(cfg.seed(), i));
			GenerationConfig g = nc.generation();
			for (int t = 0; t < ticks; t++) {
				double mult = multiplier(g, t);
				double noiseR = 1 + g.noiseFraction() * (2 * rng.nextDouble() - 1);
				double noiseS = 1 + g.noiseFraction() * (2 * rng.nextDouble() - 1);
				double burst = rng.nextDouble() < g.burstProbabilityPerMin() ? g.burstKg() : 0;
				r[i][t] = round1(Math.max(0, g.recyclableKgPerMin() * mult * noiseR) + 0.4 * burst);
				s[i][t] = round1(Math.max(0, g.residualKgPerMin() * mult * noiseS) + 0.6 * burst);
			}
		}
		return new WorkloadPlan(ids, r, s);
	}

	private static long mix(long seed, int index) {
		long z = seed * SALT + (index + 1) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	private static double multiplier(GenerationConfig g, int tick) {
		double m = 1.0;
		for (Peak p : g.peaks()) {
			if (tick >= p.fromTick() && tick < p.toTick()) {
				m *= p.multiplier();
			}
		}
		return m;
	}

	private static double round1(double v) {
		return Math.round(v * 10.0) / 10.0;
	}

	/** Waste generated in neighbourhood {@code id} during tick {@code tick}. */
	public Load at(String id, int tick) {
		int i = neighbourhoodIds.indexOf(id);
		if (i < 0 || tick < 0 || tick >= recyclable[i].length) {
			return Load.ZERO;
		}
		return new Load(recyclable[i][tick], residual[i][tick]);
	}

	public List<String> neighbourhoodIds() {
		return neighbourhoodIds;
	}

	public int ticks() {
		return recyclable.length == 0 ? 0 : recyclable[0].length;
	}

	public Load total(String id) {
		Load sum = Load.ZERO;
		for (int t = 0; t < ticks(); t++) {
			sum = sum.plus(at(id, t));
		}
		return sum;
	}

	/** Serializable view: neighbourhood to per-tick [recyclable, residual]. */
	public Map<String, List<double[]>> asSeries() {
		Map<String, List<double[]>> m = new LinkedHashMap<>();
		for (int i = 0; i < neighbourhoodIds.size(); i++) {
			List<double[]> l = new ArrayList<>();
			for (int t = 0; t < ticks(); t++) {
				l.add(new double[] { recyclable[i][t], residual[i][t] });
			}
			m.put(neighbourhoodIds.get(i), l);
		}
		return m;
	}
}
