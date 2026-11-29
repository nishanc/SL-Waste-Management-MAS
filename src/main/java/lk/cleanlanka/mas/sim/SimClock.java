package lk.cleanlanka.mas.sim;

/**
 * Current simulation tick and phase. Written only by the scheduler thread (through
 * {@link PhaseActivator}); read by agents during their activation. Volatile so that the
 * session controller can report progress safely.
 */
public final class SimClock {

	private volatile int tick;
	private volatile Phase phase = Phase.ENV_BEGIN;

	public int tick() {
		return tick;
	}

	public Phase phase() {
		return phase;
	}

	void set(int tick, Phase phase) {
		this.tick = tick;
		this.phase = phase;
	}

	void setPhase(Phase phase) {
		this.phase = phase;
	}

	@Override
	public String toString() {
		return "t=" + tick + "/" + phase;
	}
}
