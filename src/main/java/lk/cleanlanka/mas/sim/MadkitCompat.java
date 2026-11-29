package lk.cleanlanka.mas.sim;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import madkit.kernel.Agent;

/**
 * Work-around for a thread-safety issue observed in MaDKit 6.0.5.
 * <p>
 * {@code madkit.kernel.Agent.isThreaded()} caches, per agent class, whether the class
 * declares {@code onLive()}/{@code live()} in a static, non-synchronised fastutil
 * {@code Reference2BooleanArrayMap}. When one kernel is shutting down while another kernel
 * launches agents (e.g. consecutive experiment runs or a dashboard reset), concurrent
 * insertions can corrupt the map ({@code ArrayIndexOutOfBoundsException} was reproduced).
 * <p>
 * This class pre-populates that cache once, on a single thread, for every agent class the
 * application uses, computing exactly MaDKit's own rule. Afterwards MaDKit only reads the
 * map, and concurrent reads of an unchanging array map are safe. MaDKit's behaviour is not
 * otherwise altered.
 */
public final class MadkitCompat {

	private static boolean done;

	private MadkitCompat() {
	}

	public static synchronized void prewarmThreadedClassCache() {
		if (done) {
			return;
		}
		List<Class<?>> classes = new ArrayList<>(List.of(CleanLankaLauncher.class, WasteEnvironment.class,
				WasteScheduler.class, WasteViewer.class, EventRecorder.class, madkit.simulation.SimuModel.class,
				lk.cleanlanka.mas.agents.NeighbourhoodAgent.class, lk.cleanlanka.mas.agents.TruckAgent.class,
				lk.cleanlanka.mas.agents.FacilityAgent.class,
				lk.cleanlanka.mas.verify.MinimalMessagingExample.PingAgent.class,
				lk.cleanlanka.mas.verify.MinimalMessagingExample.PongAgent.class));
		for (String name : List.of("madkit.kernel.KernelAgent", "madkit.kernel.NetworkAgent",
				"madkit.gui.ConsoleAgent")) {
			try {
				classes.add(Class.forName(name));
			} catch (ClassNotFoundException e) {
				// not present in this MaDKit version: nothing to warm
			}
		}
		try {
			Field f = Agent.class.getDeclaredField("threadedClasses");
			f.setAccessible(true);
			@SuppressWarnings("unchecked")
			Map<Class<?>, Boolean> cache = (Map<Class<?>, Boolean>) f.get(null);
			synchronized (cache) {
				for (Class<?> c : classes) {
					if (!cache.containsKey(c)) {
						cache.put(c, declaresLife(c));
					}
				}
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			System.err.println("[CleanLanka] MaDKit thread-class cache pre-warm skipped: " + e);
		}
		done = true;
	}

	/** Same rule as MaDKit's Agent.isThreaded(). */
	static boolean declaresLife(Class<?> start) {
		Class<?> c = start;
		while (c != null && c != Agent.class) {
			for (String m : new String[] { "onLive", "live" }) {
				try {
					c.getDeclaredMethod(m);
					return true;
				} catch (NoSuchMethodException e) {
					// continue
				}
			}
			c = c.getSuperclass();
		}
		return false;
	}
}
