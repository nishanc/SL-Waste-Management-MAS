package lk.cleanlanka.mas.sim;

import java.util.Objects;

import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.ProtocolConfig;
import lk.cleanlanka.mas.config.WorkloadPlan;
import lk.cleanlanka.mas.model.RoadNetwork;

/**
 * Immutable per-run wiring shared by the run's agents: scenario, static map (common
 * knowledge), clock, naming service and the recorder used for instrumentation.
 */
public final class RunContext {

	private final String runId;
	private final ScenarioConfig config;
	private final RoadNetwork network;
	private final WorkloadPlan workload;
	private final SimClock clock = new SimClock();
	private final AgentDirectory directory = new AgentDirectory();
	private volatile EventRecorder recorder;
	private volatile boolean agentLogs;

	public RunContext(String runId, ScenarioConfig config) {
		this.runId = Objects.requireNonNull(runId);
		this.config = Objects.requireNonNull(config);
		config.validate();
		this.network = config.buildNetwork();
		this.workload = WorkloadPlan.generate(config);
	}

	void attachRecorder(EventRecorder r) {
		if (recorder != null) {
			throw new IllegalStateException("Recorder already attached");
		}
		recorder = r;
	}

	/** Agents write their sends, receipts and decisions to their MaDKit logger (per-agent windows). */
	void enableAgentLogs() {
		agentLogs = true;
	}

	void disableAgentLogs() {
		agentLogs = false;
	}

	public boolean agentLogs() {
		return agentLogs;
	}

	public String runId() {
		return runId;
	}

	public ScenarioConfig config() {
		return config;
	}

	public ProtocolConfig protocol() {
		return config.protocol();
	}

	public RoadNetwork network() {
		return network;
	}

	public WorkloadPlan workload() {
		return workload;
	}

	public SimClock clock() {
		return clock;
	}

	public int tick() {
		return clock.tick();
	}

	public AgentDirectory directory() {
		return directory;
	}

	public EventRecorder recorder() {
		return recorder;
	}

	/** Travel minutes for a distance at the scenario truck speed (rounded up). */
	public int travelMinutes(double km) {
		return (int) Math.ceil(km / config.truckSpeedKmPerMin() - 1e-9);
	}
}
