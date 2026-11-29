package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.agents.CleanLankaAgent;
import lk.cleanlanka.mas.sim.CleanLankaLauncher;
import lk.cleanlanka.mas.sim.SimulationSession;
import madkit.simulation.SimuOrganization;

import static lk.cleanlanka.mas.sim.CleanLankaOrganization.*;

/** Agents really hold MaDKit roles; application groups are separate from MaDKit engine groups. */
class OrganizationTest {

	@Test
	void rolesAndGroupsAreRegisteredInMadkit() {
		try (SimulationSession s = SimulationSession.create(TestRuns.base(), "org-test", null)) {
			CleanLankaLauncher l = s.launcher();
			assertEquals(4, l.getAgentsWithRole(COMMUNITY, COLLECTION, REQUESTER).size(), "requesters");
			assertEquals(3, l.getAgentsWithRole(COMMUNITY, COLLECTION, COLLECTOR).size(), "collectors");
			assertEquals(3, l.getAgentsWithRole(COMMUNITY, PROCESSING, TRANSPORTER).size(), "transporters");
			assertEquals(1, l.getAgentsWithRole(COMMUNITY, PROCESSING, RECYCLER).size(), "recycler");
			assertEquals(1, l.getAgentsWithRole(COMMUNITY, PROCESSING, DISPOSAL_OPERATOR).size(), "disposal");
			assertEquals(2, l.getAgentsWithRole(COMMUNITY, MONITORING, OBSERVER).size(), "observers");
			assertEquals(5, l.getAgentsWithRole(COMMUNITY, MONITORING, REPORTER).size(), "reporters");
			// MaDKit's own simulation engine group, distinct from the application groups
			assertEquals(1, l.getAgentsWithRole(COMMUNITY, SimuOrganization.ENGINE_GROUP,
					SimuOrganization.SCHEDULER_ROLE).size(), "scheduler role");
			CleanLankaAgent t1 = l.appAgents().stream().filter(a -> a.id().equals("T1")).findFirst().orElseThrow();
			assertEquals(List.of("collection/collector", "processing/transporter", "monitoring/reporter"), t1.roles(),
					"a truck plays roles in three groups");
			assertTrue(t1.isAlive());
		}
	}
}
