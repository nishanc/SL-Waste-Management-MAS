package lk.cleanlanka.mas.sim;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import lk.cleanlanka.mas.agents.CleanLankaAgent;
import madkit.kernel.AgentAddress;

/**
 * Naming service of one run (comparable to a FIPA Agent Management System "white pages").
 * It maps MaDKit agent addresses to stable application identifiers so that ACL agent
 * identifiers, traces and deterministic tie-breaks never depend on MaDKit's internal,
 * JVM-global agent counters. It is <em>not</em> a message channel: all messages are sent
 * through MaDKit.
 */
public final class AgentDirectory {

	private final Map<Integer, String> idsByHash = new ConcurrentHashMap<>();
	private final Map<String, CleanLankaAgent> agents = Collections.synchronizedMap(new TreeMap<>());

	public void register(CleanLankaAgent agent) {
		idsByHash.put(agent.hashCode(), agent.id());
		agents.put(agent.id(), agent);
	}

	/** Names a non-application agent (e.g. the MaDKit viewer) so traces stay deterministic. */
	public void registerName(madkit.kernel.Agent agent, String appId) {
		idsByHash.put(agent.hashCode(), appId);
	}

	/** Application id for a MaDKit address, or a placeholder if unknown. */
	public String idOf(AgentAddress address) {
		if (address == null) {
			return "?";
		}
		return idsByHash.getOrDefault(address.hashCode(), "madkit#" + address.hashCode());
	}

	/** Registered application agents in id order (used by recorder/viewer only). */
	public List<CleanLankaAgent> agents() {
		synchronized (agents) {
			return new ArrayList<>(agents.values());
		}
	}

	public Collection<String> ids() {
		synchronized (agents) {
			return new ArrayList<>(agents.keySet());
		}
	}
}
