package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

class HistoryWindowChoiceTest {
	@Test
	void testNamedWindowsRequireBothAnAllowedPresetAndMatchingConcreteDuration() {
		var from = Instant.parse("2026-10-25T00:00:00Z");
		var hours = Map.of("1h", 1, "24h", 24, "7d", 168, "30d", 720);
		hours.forEach((preset, width) -> {
			assertEquals(preset, HistoryWindowChoice.selected(preset, from, from.plus(Duration.ofHours(width)), false));
			assertEquals("custom", HistoryWindowChoice.selected(preset, from, from.plusSeconds(1), false));
		});
		assertEquals("custom", HistoryWindowChoice.selected(null, from, from.plus(Duration.ofHours(24)), false));
		assertEquals("custom", HistoryWindowChoice.selected("custom", from, from.plus(Duration.ofHours(24)), false));
		assertEquals("custom", HistoryWindowChoice.selected("unknown", from, from.plus(Duration.ofHours(24)), false));
		assertEquals("custom", HistoryWindowChoice.selected("4d", from, from.plus(Duration.ofDays(4)), false));
		assertEquals("4d", HistoryWindowChoice.selected("4d", from, from.plus(Duration.ofDays(4)), true));
		assertEquals("custom", HistoryWindowChoice.selected("7d", from, from.plus(Duration.ofDays(7)), true));
	}
}
