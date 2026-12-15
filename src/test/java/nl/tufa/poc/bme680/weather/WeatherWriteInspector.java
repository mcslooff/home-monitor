package nl.tufa.poc.bme680.weather;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/** Records only UPDATE column names, never SQL values, payloads or credentials. */
public final class WeatherWriteInspector implements StatementInspector {
	private static final Set<Set<String>> COLUMN_SETS = ConcurrentHashMap.newKeySet();

	@Override
	public String inspect(String sql) {
		String normalized = sql.toLowerCase(Locale.ROOT).replace("`", "");
		if (normalized.startsWith("update weather_observation set ")) {
			String assignments = normalized.substring(normalized.indexOf(" set ") + 5, normalized.indexOf(" where "));
			COLUMN_SETS.add(Arrays.stream(assignments.split(",")).map(part -> part.substring(0, part.indexOf('=')).strip())
					.collect(Collectors.toUnmodifiableSet()));
		}
		return sql;
	}

	public static void clear() {
		COLUMN_SETS.clear();
	}

	public static Set<Set<String>> columnSets() {
		return Set.copyOf(COLUMN_SETS);
	}
}
