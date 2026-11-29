package lk.cleanlanka.mas.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import madkit.kernel.Agent;
import madkit.simulation.scheduler.MethodActivator;

/**
 * A MaDKit {@link MethodActivator} bound to one {@link Phase}. Before invoking the behaviour
 * method on the agents playing its role, it stamps the phase on the shared clock and sorts
 * the agents by their (application) name, which gives a stable activation order that does
 * not depend on launch timing or MaDKit's internal agent counters.
 */
public final class PhaseActivator extends MethodActivator {

	private final Phase phase;
	private final SimClock clock;

	public PhaseActivator(String group, String role, String method, Phase phase, SimClock clock) {
		super(group, role, method);
		this.phase = phase;
		this.clock = clock;
	}

	public Phase phase() {
		return phase;
	}

	@Override
	public void execute(Object... args) {
		clock.setPhase(phase);
		List<Agent> agents = new ArrayList<>(getAgents());
		agents.sort(Comparator.comparing(Agent::getName));
		execute(agents, args);
	}

	@Override
	public String toString() {
		return phase + " " + super.toString();
	}
}
