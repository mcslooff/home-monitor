package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** Presentation metadata never replaces the concrete reporting boundaries. */
final class HistoryWindowChoice {
	private static final Map<String, Duration> DURATIONS = Map.of("1h", Duration.ofHours(1),
			"24h", Duration.ofHours(24), "4d", Duration.ofDays(4),
			"7d", Duration.ofDays(7), "30d", Duration.ofDays(30));

	private HistoryWindowChoice() {
	}

	static String selected(String requested, Instant from, Instant to, boolean weather) {
		var duration = DURATIONS.get(requested == null ? "" : requested);
		boolean allowed = weather ? !"7d".equals(requested) && !"30d".equals(requested) : !"4d".equals(requested);
		return allowed && duration != null && duration.equals(Duration.between(from, to)) ? requested : "custom";
	}
}
