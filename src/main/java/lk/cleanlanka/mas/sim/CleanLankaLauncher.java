package lk.cleanlanka.mas.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import lk.cleanlanka.mas.agents.CleanLankaAgent;
import lk.cleanlanka.mas.agents.FacilityAgent;
import lk.cleanlanka.mas.agents.NeighbourhoodAgent;
import lk.cleanlanka.mas.agents.TruckAgent;
import lk.cleanlanka.mas.config.ScenarioConfig.FacilityConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.NeighbourhoodConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.TruckConfig;
import madkit.kernel.Agent.ReturnCode;
import madkit.kernel.Scheduler;
import madkit.simulation.EngineAgents;
import madkit.simulation.SimuEnvironment;
import madkit.simulation.SimuLauncher;

/**
 * MaDKit {@link SimuLauncher} of one CleanLanka run. It names the simulation community
 * {@value CleanLankaOrganization#COMMUNITY}, launches the engine agents (environment,
 * scheduler, viewer) and then the application agents in a fixed order: recorder,
 * neighbourhoods, trucks, facilities.
 */
@EngineAgents(scheduler = WasteScheduler.class, environment = WasteEnvironment.class, viewers = WasteViewer.class)
public final class CleanLankaLauncher extends SimuLauncher {

	private final RunContext ctx;
	private final Consumer<UiFrame> listener;
	private final EventRecorder recorder;
	private final List<CleanLankaAgent> appAgents = new ArrayList<>();
	private WasteEnvironment env;
	private WasteScheduler scheduler;
	private WasteViewer viewer;

	public CleanLankaLauncher(RunContext ctx, Consumer<UiFrame> listener) {
		this.ctx = ctx;
		this.listener = listener;
		this.recorder = new EventRecorder(ctx);
	}

	@Override
	public String getCommunity() {
		return CleanLankaOrganization.COMMUNITY;
	}

	@Override
	@SuppressWarnings("unchecked")
	protected <E extends SimuEnvironment> E onLaunchEnvironment() {
		env = new WasteEnvironment(ctx);
		require(launchAgent(env), "environment");
		return (E) env;
	}

	@Override
	@SuppressWarnings("unchecked")
	protected <S extends Scheduler<?>> S onLaunchScheduler() {
		scheduler = new WasteScheduler(ctx);
		require(launchAgent(scheduler), "scheduler");
		return (S) scheduler;
	}

	@Override
	protected void onLaunchSimulatedAgents() {
		launchApp(recorder);
		for (NeighbourhoodConfig n : ctx.config().neighbourhoods()) {
			launchApp(new NeighbourhoodAgent(n, ctx));
		}
		for (TruckConfig t : ctx.config().trucks()) {
			launchApp(new TruckAgent(t, ctx));
		}
		for (FacilityConfig f : ctx.config().facilities()) {
			launchApp(new FacilityAgent(f, ctx));
		}
	}

	@Override
	protected void onLaunchViewers() {
		viewer = new WasteViewer(ctx, listener);
		require(launchAgent(viewer), "viewer");
	}

	private void launchApp(CleanLankaAgent a) {
		require(launchAgent(a), a.id());
		appAgents.add(a);
	}

	private static void require(ReturnCode rc, String what) {
		if (rc != ReturnCode.SUCCESS) {
			throw new IllegalStateException("Could not launch " + what + ": " + rc);
		}
	}

	@Override
	protected void onEnd() {
		for (CleanLankaAgent a : appAgents) {
			if (a.isAlive()) {
				killAgent(a);
			}
		}
		super.onEnd(); // kills model, environment and viewers
	}

	public WasteEnvironment environment() {
		return env;
	}

	public WasteScheduler scheduler() {
		return scheduler;
	}

	public EventRecorder recorder() {
		return recorder;
	}

	public List<CleanLankaAgent> appAgents() {
		return List.copyOf(appAgents);
	}
}
