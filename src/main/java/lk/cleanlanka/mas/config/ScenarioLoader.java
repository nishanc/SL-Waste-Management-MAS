package lk.cleanlanka.mas.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Loads scenario JSON files from the classpath or the file system. */
public final class ScenarioLoader {

	/** Bundled scenarios (classpath resources under /scenarios). */
	public static final List<String> BUNDLED = List.of("default-council.json", "festival-week.json");

	private ScenarioLoader() {
	}

	public static ScenarioConfig loadBundled(String fileName) {
		try (InputStream in = ScenarioLoader.class.getResourceAsStream("/scenarios/" + fileName)) {
			if (in == null) {
				throw new IllegalArgumentException("Bundled scenario not found: " + fileName);
			}
			ScenarioConfig c = Json.mapper().readValue(in, ScenarioConfig.class);
			c.validate();
			return c;
		} catch (IOException e) {
			throw new IllegalStateException("Cannot read scenario " + fileName, e);
		}
	}

	public static ScenarioConfig loadDefault() {
		return loadBundled(BUNDLED.get(0));
	}

	public static ScenarioConfig loadFile(Path path) throws IOException {
		ScenarioConfig c = Json.mapper().readValue(Files.readAllBytes(path), ScenarioConfig.class);
		c.validate();
		return c;
	}

	/** Loads either a bundled name or a file path. */
	public static ScenarioConfig load(String nameOrPath) throws IOException {
		if (BUNDLED.contains(nameOrPath)) {
			return loadBundled(nameOrPath);
		}
		Path p = Path.of(nameOrPath);
		if (Files.exists(p)) {
			return loadFile(p);
		}
		return loadBundled(nameOrPath.endsWith(".json") ? nameOrPath : nameOrPath + ".json");
	}
}
