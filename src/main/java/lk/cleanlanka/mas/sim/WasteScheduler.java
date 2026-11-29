package lk.cleanlanka.mas.sim;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import lk.cleanlanka.mas.record.SimEvent.EventType;
import madkit.action.SchedulingAction;
import madkit.kernel.Activator;
import madkit.messages.SchedulingMessage;
import madkit.simulation.scheduler.TickBasedScheduler;

import static lk.cleanlanka.mas.sim.CleanLankaOrganization.COLLECTION;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.COLLECTOR;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.DISPOSAL_OPERATOR;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.MONITORING;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.OBSERVER;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.PROCESSING;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.RECYCLER;
import static lk.cleanlanka.mas.sim.CleanLankaOrganization.REQUESTER;
import static madkit.simulation.SimuOrganization.ENVIRONMENT_ROLE;
import static madkit.simulation.SimuOrganization.VIEWER_ROLE;

/**
 * MaDKit tick-based scheduler of the CleanLanka simulation (1 tick = 1 minute).
 * <p>
 * Each {@link #doSimulationStep()} runs the {@link PhaseActivator}s in {@link Phase} order.
 * The scheduler only advances time and activates behaviours; it makes no allocation
 * decisions. Run / pause / step / shutdown arrive as MaDKit {@link SchedulingMessage}s
 * and are handled by MaDKit between steps, i.e. always at a tick boundary.
 * <p>
 * {@link #setDelayMillis(int)} is a presentation delay applied after a completed step; it
 * cannot change results because every decision is made on this single thread from
 * simulation state only.
 */
public final class WasteScheduler extends TickBasedScheduler {

	private final RunContext ctx;
	private volatile int delayMillis;
	private volatile boolean finished;
	private volatile Throwable failure;
	private final CompletableFuture<Integer> finishedFuture = new CompletableFuture<>();
	private final CompletableFuture<Void> terminated = new CompletableFuture<>();

	public WasteScheduler(RunContext ctx) {
		this.ctx = ctx;
	}

	@Override
	protected void onActivation() {
		super.onActivation();
		SimClock c = ctx.clock();
		String engine = getEngineGroup();
		List<PhaseActivator> acts = List.of(
				new PhaseActivator(engine, ENVIRONMENT_ROLE, "beginTick", Phase.ENV_BEGIN, c),
				new PhaseActivator(COLLECTION, REQUESTER, "neighbourhoodPhase", Phase.NEIGHBOURHOODS, c),
				new PhaseActivator(COLLECTION, COLLECTOR, "truckPhase", Phase.TRUCKS, c),
				new PhaseActivator(PROCESSING, RECYCLER, "facilityPhase", Phase.FACILITIES, c),
				new PhaseActivator(PROCESSING, DISPOSAL_OPERATOR, "facilityPhase", Phase.FACILITIES, c),
				new PhaseActivator(engine, ENVIRONMENT_ROLE, "physicsPhase", Phase.PHYSICS, c),
				new PhaseActivator(MONITORING, OBSERVER, "observePhase", Phase.MONITORING, c),
				new PhaseActivator(engine, ENVIRONMENT_ROLE, "recordPhase", Phase.RECORD, c),
				new PhaseActivator(engine, VIEWER_ROLE, "display", Phase.VIEW, c));
		int priority = 0;
		for (PhaseActivator a : acts) {
			addActivator(a);
			a.setPriority(priority++);
		}
	}

	@Override
	public void doSimulationStep() {
		if (finished) {
			receiveMessage(new SchedulingMessage(SchedulingAction.PAUSE));
			return;
		}
		int t = getSimuTimer().getCurrentTime().intValue();
		ctx.clock().set(t, Phase.ENV_BEGIN);
		if (t == 0) {
			ctx.recorder().event(EventType.RUN_STARTED, List.of(),
					Map.of("scenario", ctx.config().name(), "seed", ctx.config().seed(), "mode",
							ctx.config().mode().name()),
					"run " + ctx.runId() + " started");
		}
		try {
			for (Activator a : getActivators()) {
				executeAndLog(a);
			}
		} catch (RuntimeException | Error e) {
			failure = e;
			finished = true;
			ctx.recorder().event(EventType.RUN_FINISHED, List.of(), Map.of("error", String.valueOf(e)),
					"simulation step " + t + " failed: " + e);
			finishedFuture.completeExceptionally(e);
			receiveMessage(new SchedulingMessage(SchedulingAction.PAUSE));
			return;
		}
		getSimuTimer().addOneTimeUnit();
		if (t + 1 >= ctx.config().durationMinutes()) {
			finished = true;
			ctx.recorder().event(EventType.RUN_FINISHED, List.of(), null, "run " + ctx.runId() + " finished at tick "
					+ t);
			receiveMessage(new SchedulingMessage(SchedulingAction.PAUSE));
			finishedFuture.complete(t);
		}
		presentationDelay();
	}

	/**
	 * Presentation delay after a completed tick. It is cut short as soon as a scheduling
	 * command (pause, step, run, shutdown) is waiting, so long delays never make the
	 * controls feel unresponsive. It runs after the tick, so it cannot affect results.
	 */
	private void presentationDelay() {
		long end = System.currentTimeMillis() + delayMillis;
		while (!finished && System.currentTimeMillis() < end && getMailbox().isEmpty()) {
			try {
				Thread.sleep(Math.min(20, Math.max(1, end - System.currentTimeMillis())));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	@Override
	protected void onEnd() {
		try {
			super.onEnd();
		} finally {
			if (!finishedFuture.isDone()) {
				finishedFuture.completeExceptionally(new IllegalStateException("simulation shut down before the end"));
			}
			terminated.complete(null);
		}
	}

	public void setDelayMillis(int ms) {
		delayMillis = Math.max(0, ms);
	}

	public int delayMillis() {
		return delayMillis;
	}

	public boolean isFinished() {
		return finished;
	}

	public Throwable failure() {
		return failure;
	}

	/** Completes with the last tick when the configured duration has been simulated. */
	public CompletableFuture<Integer> finishedFuture() {
		return finishedFuture;
	}

	/** Completes when this scheduler agent has ended (after a SHUTDOWN). */
	public CompletableFuture<Void> terminated() {
		return terminated;
	}

	/** Next tick to be simulated. */
	public int nextTick() {
		return getSimuTimer().getCurrentTime().intValue();
	}

	public void command(SchedulingAction action) {
		receiveMessage(new SchedulingMessage(action));
	}
}
