package lk.cleanlanka.mas.sim;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.record.RunIO;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.RunSummary;
import madkit.action.KernelAction;
import madkit.action.SchedulingAction;
import madkit.kernel.Madkit;

/**
 * Controller of one simulation run: owns a dedicated MaDKit kernel, launches the
 * {@link CleanLankaLauncher}, forwards run/pause/step to the MaDKit scheduler as
 * {@code SchedulingMessage}s, queues user commands for the next tick boundary, and shuts
 * everything down on {@link #close()}.
 * <p>
 * Thread model: the simulation runs on MaDKit's scheduler thread; the caller (JavaFX UI
 * thread, test thread, CLI) only sends commands and reads immutable/copied data.
 */
public final class SimulationSession implements AutoCloseable {

	public enum State {
		READY, RUNNING, PAUSED, FINISHED, FAILED, CLOSED
	}

	private static final AtomicInteger COUNTER = new AtomicInteger();

	private final RunContext ctx;
	private final String label;
	private final Madkit madkit;
	private final CleanLankaLauncher launcher;
	private final String createdAt;
	private volatile State state = State.READY;

	private SimulationSession(ScenarioConfig cfg, String label, Consumer<UiFrame> listener, boolean agentWindows) {
		this.label = label;
		this.createdAt = LocalDateTime.now().toString();
		String runId = String.format(Locale.ROOT, "%s-seed%d-%s-%02d",
				label.replaceAll("[^A-Za-z0-9]+", "_"), cfg.seed(),
				LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")),
				COUNTER.incrementAndGet() % 100);
		this.ctx = new RunContext(runId, cfg);
		if (agentWindows) {
			ctx.enableAgentLogs();
		}
		MadkitCompat.prewarmThreadedClassCache();
		this.madkit = new Madkit("--headless", "--madkitLogLevel", "OFF", "--agentLogLevel", "WARNING",
				"--kernelLogLevel", "OFF");
		this.launcher = new CleanLankaLauncher(ctx, listener);
		madkit.launchAgent(launcher);
		if (launcher.scheduler() == null || launcher.environment() == null || !launcher.isAlive()) {
			madkit.doAction(KernelAction.EXIT);
			throw new IllegalStateException("MaDKit simulation could not be launched");
		}
		if (agentWindows) {
			agentStages = AgentWindows.open(launcher.appAgents());
		}
	}

	private volatile List<madkit.kernel.FXAgentStage> agentStages = List.of();

	/**
	 * Opens or closes the classic MaDKit per-agent windows for this (possibly running) session.
	 * Logging starts from now on when opened. Must not be called on the JavaFX thread.
	 *
	 * @return number of agent windows now open
	 */
	public synchronized int setAgentWindows(boolean on) {
		requireOpen();
		if (on && agentStages.isEmpty()) {
			ctx.enableAgentLogs();
			agentStages = AgentWindows.open(launcher.appAgents());
		} else if (!on && !agentStages.isEmpty()) {
			ctx.disableAgentLogs();
			AgentWindows.close(agentStages);
			agentStages = List.of();
		}
		return agentStages.size();
	}

	/** Creates a session (agents launched, simulation not started). */
	public static SimulationSession create(ScenarioConfig cfg, String label, Consumer<UiFrame> listener) {
		return new SimulationSession(cfg, label, listener, false);
	}

	/**
	 * Same, optionally opening MaDKit's classic per-agent output windows (requires a running
	 * JavaFX application, i.e. the dashboard; must not be called on the JavaFX thread).
	 */
	public static SimulationSession create(ScenarioConfig cfg, String label, Consumer<UiFrame> listener,
			boolean agentWindows) {
		return new SimulationSession(cfg, label, listener, agentWindows);
	}

	/** Runs a complete simulation headless and returns its record. */
	public static RunRecord runHeadless(ScenarioConfig cfg, String label) {
		try (SimulationSession s = create(cfg, label, null)) {
			s.run();
			s.awaitFinished(Math.max(60, cfg.durationMinutes()));
			return s.toRecord();
		}
	}

	public void run() {
		requireOpen();
		if (!scheduler().isFinished()) {
			state = State.RUNNING;
			scheduler().command(SchedulingAction.RUN);
		}
	}

	/** Pauses at the next tick boundary. */
	public void pause() {
		requireOpen();
		scheduler().command(SchedulingAction.PAUSE);
		if (state == State.RUNNING) {
			state = State.PAUSED;
		}
	}

	/** Executes exactly one tick, then pauses. */
	public void step() {
		requireOpen();
		if (!scheduler().isFinished()) {
			state = State.PAUSED;
			scheduler().command(SchedulingAction.STEP);
		}
	}

	/** Presentation delay between ticks (does not affect results). */
	public void setDelayMillis(int ms) {
		scheduler().setDelayMillis(ms);
	}

	/** Queues a command; applied by the environment at the next tick boundary. */
	public void submit(UserCommand c) {
		requireOpen();
		launcher.environment().enqueue(c);
	}

	public void awaitFinished(long timeoutSeconds) {
		try {
			scheduler().finishedFuture().get(timeoutSeconds, TimeUnit.SECONDS);
			state = State.FINISHED;
		} catch (ExecutionException e) {
			state = State.FAILED;
			throw new IllegalStateException("Simulation failed: " + e.getCause(), e.getCause());
		} catch (TimeoutException e) {
			throw new IllegalStateException("Simulation did not finish within " + timeoutSeconds + " s", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted", e);
		}
	}

	/** Blocks until the scheduler has executed at least {@code ticks} ticks (tests). */
	public void awaitTicks(int ticks, long timeoutMillis) {
		long end = System.currentTimeMillis() + timeoutMillis;
		while (scheduler().nextTick() < ticks && System.currentTimeMillis() < end) {
			Thread.onSpinWait();
			try {
				Thread.sleep(2);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	public CompletableFuture<Integer> finished() {
		return scheduler().finishedFuture();
	}

	public boolean isFinished() {
		return scheduler().isFinished();
	}

	public State state() {
		if (state != State.CLOSED && scheduler().failure() != null) {
			return State.FAILED;
		}
		if (state != State.CLOSED && scheduler().isFinished()) {
			return State.FINISHED;
		}
		return state;
	}

	/** Number of ticks completed so far. */
	public int ticksDone() {
		return scheduler().nextTick();
	}

	public String runId() {
		return ctx.runId();
	}

	public String label() {
		return label;
	}

	public ScenarioConfig config() {
		return ctx.config();
	}

	public RunContext context() {
		return ctx;
	}

	public WasteEnvironment environment() {
		return launcher.environment();
	}

	public WasteScheduler scheduler() {
		return launcher.scheduler();
	}

	public EventRecorder recorder() {
		return launcher.recorder();
	}

	public CleanLankaLauncher launcher() {
		return launcher;
	}

	/** Copies everything recorded so far into a run record (safe while running). */
	public RunRecord toRecord() {
		EventRecorder r = recorder();
		var events = r.events();
		var messages = r.messages();
		var metrics = r.metrics();
		var requests = r.requestTable();
		RunSummary summary = RunSummary.compute(ctx.config().mode().name(), ctx.config().seed(),
				ctx.config().durationMinutes(), events, messages, metrics, requests);
		return new RunRecord(RunRecord.FORMAT_VERSION, ctx.runId(), label, createdAt, RunIO.versions(), ctx.config(),
				ctx.workload().asSeries(), events, messages, metrics, r.snapshots(), requests, summary);
	}

	private void requireOpen() {
		if (state == State.CLOSED) {
			throw new IllegalStateException("Session closed");
		}
	}

	/** Shuts down the scheduler (which kills launcher and agents) and the MaDKit kernel. */
	@Override
	public void close() {
		if (state == State.CLOSED) {
			return;
		}
		state = State.CLOSED;
		try {
			WasteScheduler s = scheduler();
			if (s != null && s.isAlive()) {
				s.command(SchedulingAction.SHUTDOWN);
				s.terminated().get(15, TimeUnit.SECONDS);
			}
		} catch (Exception e) {
			// fall through to kernel exit
		} finally {
			AgentWindows.close(agentStages); // before the kernel's own shutdown looks at them
			madkit.doAction(KernelAction.EXIT);
		}
	}

	public boolean isClosed() {
		return state == State.CLOSED;
	}
}
