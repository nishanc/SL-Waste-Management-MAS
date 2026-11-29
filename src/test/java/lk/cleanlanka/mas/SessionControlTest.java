package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.sim.SimulationSession;
import lk.cleanlanka.mas.sim.UserCommand;

/** Start / pause / step / resume / commands / reset (close) / speed independence. */
class SessionControlTest {

	@Test
	void stepPauseResumeAndShutdown() throws Exception {
		ScenarioConfig cfg = TestRuns.base().withDuration(40);
		SimulationSession s = SimulationSession.create(cfg, "control-test", null);
		try {
			assertEquals(0, s.ticksDone(), "not started yet");
			for (int i = 1; i <= 3; i++) {
				s.step();
				s.awaitTicks(i, 10_000);
			}
			Thread.sleep(200);
			assertEquals(3, s.ticksDone(), "single-step executes exactly one tick each");

			// A command submitted while paused is applied at the next tick boundary.
			s.submit(new UserCommand.Breakdown("T3", 5, "test"));
			s.step();
			s.awaitTicks(4, 10_000);
			SimEvent applied = s.recorder().events().stream().filter(e -> e.type() == EventType.TRUCK_BROKEN_DOWN)
					.findFirst().orElseThrow();
			assertEquals(3, applied.tick(), "applied at the start of the next tick");
			assertEquals("ENV_BEGIN", applied.phase());

			s.setDelayMillis(20);
			s.run();
			s.awaitTicks(10, 10_000);
			s.pause();
			Thread.sleep(300);
			int paused = s.ticksDone();
			Thread.sleep(300);
			assertEquals(paused, s.ticksDone(), "no progress while paused");
			assertTrue(paused < 40);

			s.setDelayMillis(0);
			s.run();
			s.awaitFinished(60);
			assertTrue(s.isFinished());
			assertEquals(40, s.ticksDone());
			s.run(); // running a finished simulation does nothing
			Thread.sleep(100);
			assertEquals(40, s.ticksDone());
		} finally {
			s.close();
		}
		assertTrue(s.isClosed());
		s.scheduler().terminated().get(10, TimeUnit.SECONDS);
		assertFalse(s.scheduler().isAlive(), "scheduler agent ended");
		assertFalse(s.launcher().isAlive(), "launcher agent ended");
		assertTrue(s.launcher().appAgents().stream().noneMatch(a -> a.isAlive()), "application agents killed");
		s.close(); // idempotent
	}

	@Test
	void presentationSpeedDoesNotChangeResults() {
		ScenarioConfig cfg = TestRuns.base().withDuration(30);
		RunRecord fast = SimulationSession.runHeadless(cfg, "speed-fast");
		RunRecord slow;
		try (SimulationSession s = SimulationSession.create(cfg, "speed-slow", null)) {
			s.setDelayMillis(15);
			s.run();
			s.awaitFinished(120);
			slow = s.toRecord();
		}
		assertEquals(DeterminismTest.traceKey(fast), DeterminismTest.traceKey(slow));
		assertEquals(fast.metrics(), slow.metrics());
	}

	@Test
	void resetCreatesAFreshIndependentRun() {
		ScenarioConfig cfg = TestRuns.base().withDuration(20);
		RunRecord first = SimulationSession.runHeadless(cfg, "reset-1");
		RunRecord second = SimulationSession.runHeadless(cfg, "reset-2");
		assertEquals(first.metrics(), second.metrics(), "a reset run starts from the same initial state");
	}
}
