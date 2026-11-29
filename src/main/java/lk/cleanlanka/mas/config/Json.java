package lk.cleanlanka.mas.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/** Shared Jackson configuration for scenario files, run records and message content. */
public final class Json {

	private static final ObjectMapper MAPPER = new ObjectMapper()
			.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
			.configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
			.configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

	private Json() {
	}

	public static ObjectMapper mapper() {
		return MAPPER;
	}

	/** Compact single-line JSON (used for ACL message content). */
	public static String compact(Object o) {
		try {
			return MAPPER.writeValueAsString(o);
		} catch (Exception e) {
			throw new IllegalStateException("JSON serialisation failed for " + o, e);
		}
	}
}
