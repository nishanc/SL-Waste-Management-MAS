package lk.cleanlanka.mas.record;

import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

import lk.cleanlanka.mas.config.Json;

/** Saves and loads run records (JSON) and exports metric/message/event tables (CSV). */
public final class RunIO {

	private RunIO() {
	}

	/** Dependency and application versions (from the build) plus the Java runtime. */
	public static Map<String, String> versions() {
		Map<String, String> m = new LinkedHashMap<>();
		Properties p = new Properties();
		try (InputStream in = RunIO.class.getResourceAsStream("/cleanlanka-version.properties")) {
			if (in != null) {
				p.load(in);
			}
		} catch (IOException e) {
			// fall through with defaults
		}
		m.put("application", p.getProperty("application.version", "dev"));
		m.put("madkit", p.getProperty("madkit.version", "unknown"));
		m.put("javafx", p.getProperty("javafx.version", "unknown"));
		m.put("jackson", p.getProperty("jackson.version", "unknown"));
		m.put("java.runtime", System.getProperty("java.runtime.version", "?"));
		m.put("java.vendor", System.getProperty("java.vendor", "?"));
		m.put("os", System.getProperty("os.name", "?") + " " + System.getProperty("os.arch", "?"));
		m.put("acl", "FIPA ACL message structure SC00061G, communicative acts SC00037J, string encoding SC00070I");
		return m;
	}

	public static void saveJson(RunRecord r, Path file) throws IOException {
		Files.createDirectories(file.toAbsolutePath().getParent());
		Json.mapper().writerWithDefaultPrettyPrinter().writeValue(file.toFile(), r);
	}

	public static RunRecord loadJson(Path file) throws IOException {
		RunRecord r = Json.mapper().readValue(file.toFile(), RunRecord.class);
		if (r.formatVersion() != RunRecord.FORMAT_VERSION) {
			throw new IOException("Unsupported run format " + r.formatVersion());
		}
		return r;
	}

	/**
	 * Writes run.json and the CSV tables into {@code dir}. Returns the list of files written.
	 */
	public static List<Path> exportAll(RunRecord r, Path dir) throws IOException {
		Files.createDirectories(dir);
		List<Path> out = new ArrayList<>();
		Path json = dir.resolve("run.json");
		saveJson(r, json);
		out.add(json);
		out.add(writeMetrics(r, dir.resolve("metrics.csv")));
		out.add(writeMessages(r, dir.resolve("messages.csv")));
		out.add(writeEvents(r, dir.resolve("events.csv")));
		out.add(writeRequests(r, dir.resolve("requests.csv")));
		out.add(writeMatrix(r, dir.resolve("truck_neighbourhood_collections.csv")));
		out.add(writeSummary(r, dir.resolve("summary.csv")));
		return out;
	}

	static String csv(Object o) {
		String s = o == null ? "" : String.valueOf(o);
		if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
			return "\"" + s.replace("\"", "\"\"") + "\"";
		}
		return s;
	}

	private static String f(double v) {
		return String.format(Locale.ROOT, "%.3f", v);
	}

	private static Path writeMetrics(RunRecord r, Path file) throws IOException {
		Set<String> trucks = new TreeSet<>();
		Set<String> facilities = new TreeSet<>();
		r.metrics().forEach(m -> {
			trucks.addAll(m.travelKmByTruck().keySet());
			facilities.addAll(m.facilityQueue().keySet());
		});
		try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			List<String> h = new ArrayList<>(List.of("tick", "collected_recyclable_kg", "collected_residual_kg",
					"uncollected_recyclable_kg", "uncollected_residual_kg", "on_trucks_kg", "overflow_kg",
					"overflowing_neighbourhoods", "cumulative_overflow_kg_min", "outstanding_requests",
					"oldest_outstanding_age_min", "served_requests", "mean_wait_min", "max_wait_min",
					"unserved_requests", "partial_collections", "total_travel_km", "messages_sent", "broken_trucks",
					"mass_balance_error_kg"));
			facilities.forEach(fa -> h.addAll(List.of("delivered_" + fa + "_kg", "queue_" + fa, "unloading_" + fa)));
			trucks.forEach(t -> h.addAll(List.of("travel_km_" + t, "utilisation_" + t)));
			w.write(String.join(",", h) + "\n");
			for (MetricSample m : r.metrics()) {
				List<String> row = new ArrayList<>(List.of(Integer.toString(m.tick()), f(m.collectedRecyclableKg()),
						f(m.collectedResidualKg()), f(m.uncollectedRecyclableKg()), f(m.uncollectedResidualKg()),
						f(m.onTrucksKg()), f(m.overflowKg()), Integer.toString(m.overflowingNeighbourhoods()),
						f(m.cumulativeOverflowKgMinutes()), Integer.toString(m.outstandingRequests()),
						Integer.toString(m.oldestOutstandingAgeMin()), Integer.toString(m.servedRequests()),
						f(m.meanWaitMin()), Integer.toString(m.maxWaitMin()), Integer.toString(m.unservedRequests()),
						Integer.toString(m.partialCollections()), f(m.totalTravelKm()), Long.toString(m.messagesSent()),
						Integer.toString(m.brokenTrucks()), String.format(Locale.ROOT, "%.6f", m.massBalanceErrorKg())));
				for (String fa : facilities) {
					row.add(f(m.deliveredByFacilityKg().getOrDefault(fa, 0.0)));
					row.add(Integer.toString(m.facilityQueue().getOrDefault(fa, 0)));
					row.add(Integer.toString(m.facilityUnloading().getOrDefault(fa, 0)));
				}
				for (String t : trucks) {
					row.add(f(m.travelKmByTruck().getOrDefault(t, 0.0)));
					row.add(f(m.utilisationByTruck().getOrDefault(t, 0.0)));
				}
				w.write(String.join(",", row) + "\n");
			}
		}
		return file;
	}

	private static Path writeMessages(RunRecord r, Path file) throws IOException {
		try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			w.write("seq,tick,phase,status,agent,message_id,type,performative,protocol,sender,receivers,"
					+ "conversation_id,in_reply_to,request_id,revision,assignment_version,reply_by,sent_tick,summary,"
					+ "madkit_code,note,content\n");
			for (MessageRecord m : r.messages()) {
				w.write(String.join(",", csv(m.seq()), csv(m.tick()), csv(m.phase()), csv(m.status()), csv(m.agent()),
						csv(m.messageId()), csv(m.type()), csv(m.performative()), csv(m.protocol()), csv(m.sender()),
						csv(String.join(" ", m.receivers())), csv(m.conversationId()), csv(m.inReplyTo()),
						csv(m.requestId()), csv(m.revision()), csv(m.assignmentVersion()), csv(m.replyBy()),
						csv(m.sentTick()), csv(m.summary()), csv(m.madkitCode()), csv(m.note()), csv(m.content())));
				w.write("\n");
			}
		}
		return file;
	}

	private static Path writeEvents(RunRecord r, Path file) throws IOException {
		try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			w.write("run_id,seq,tick,phase,type,entities,text,details\n");
			for (SimEvent e : r.events()) {
				w.write(String.join(",", csv(e.runId()), csv(e.seq()), csv(e.tick()), csv(e.phase()), csv(e.type()),
						csv(String.join(" ", e.entities())), csv(e.text()), csv(Json.compact(e.details()))));
				w.write("\n");
			}
		}
		return file;
	}

	private static Path writeRequests(RunRecord r, Path file) throws IOException {
		try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			w.write("request_id,neighbourhood,opened_tick,service_start_tick,closed_tick,status,truck,urgent,wait_min\n");
			for (Map<String, Object> q : r.requests()) {
				int opened = ((Number) q.get("openedTick")).intValue();
				int start = ((Number) q.get("serviceStartTick")).intValue();
				w.write(String.join(",", csv(q.get("requestId")), csv(q.get("neighbourhood")), csv(opened), csv(start),
						csv(q.get("closedTick")), csv(q.get("status")), csv(q.get("truck")), csv(q.get("urgent")),
						start >= 0 ? Integer.toString(start - opened) : ""));
				w.write("\n");
			}
		}
		return file;
	}

	private static Path writeMatrix(RunRecord r, Path file) throws IOException {
		Set<String> ns = new TreeSet<>();
		r.summary().collectionsByTruckAndNeighbourhood().values().forEach(m -> ns.addAll(m.keySet()));
		try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			w.write("truck," + String.join(",", ns.stream().map(n -> n + "_visits").toList()) + ","
					+ String.join(",", ns.stream().map(n -> n + "_kg").toList()) + "\n");
			for (var e : r.summary().collectionsByTruckAndNeighbourhood().entrySet()) {
				List<String> row = new ArrayList<>();
				row.add(e.getKey());
				ns.forEach(n -> row.add(Integer.toString(e.getValue().getOrDefault(n, 0))));
				Map<String, Double> kg = r.summary().kgByTruckAndNeighbourhood().getOrDefault(e.getKey(), Map.of());
				ns.forEach(n -> row.add(f(kg.getOrDefault(n, 0.0))));
				w.write(String.join(",", row) + "\n");
			}
		}
		return file;
	}

	private static Path writeSummary(RunRecord r, Path file) throws IOException {
		Map<String, Object> m = Json.mapper().convertValue(r.summary(),
				new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {
				});
		try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			w.write("metric,value\n");
			w.write("run_id," + csv(r.runId()) + "\n");
			w.write("label," + csv(r.label()) + "\n");
			for (var e : m.entrySet()) {
				Object v = e.getValue();
				w.write(csv(e.getKey()) + "," + csv(v instanceof Map || v instanceof List ? Json.compact(v) : v) + "\n");
			}
		}
		return file;
	}
}
