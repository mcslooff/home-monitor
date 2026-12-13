package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.application.HistorySelection;
import nl.tufa.poc.bme680.dashboard.application.ReadHistoricalMeasurements;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketLimitException;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementMetric;

class HistorySelectionTest {
	private final Instant now = Instant.parse("2026-10-25T12:00:00Z");

	@Test
	void testPresetsAreElapsedTimeEvenAcrossDstAndResolveConcreteBounds() {
		for (var preset : Map.of("1h", 1, "24h", 24, "7d", 168, "30d", 720).entrySet()) {
			var selection = HistorySelection.parse("Room", Map.of("range", preset.getKey()), now, false);
			assertEquals(now, selection.window().to());
			assertEquals(Duration.ofHours(preset.getValue()), Duration.between(selection.window().from(), now));
		}
		assertEquals(now.minus(Duration.ofHours(24)), HistorySelection.parse("Room", Map.of(), now, false).window().from());
	}

	@Test
	void testOffsetBoundsDistinguishBothLocalAutumnHoursAndRequireBothOffsets() {
		var selection = HistorySelection.parse("Room", Map.of(
				"from", "2026-10-25T02:30:00+02:00", "to", "2026-10-25T02:30:00+01:00"), now, false);
		assertEquals(Duration.ofHours(1), Duration.between(selection.window().from(), selection.window().to()));
		for (var invalid : java.util.List.of(Map.of("from", "2026-10-25T02:30:00", "to", now.toString()),
				Map.of("from", now.toString()), Map.of("to", now.toString()),
				Map.of("range", "24h", "from", now.minusSeconds(1).toString(), "to", now.toString()),
				Map.of("from", "2026-03-29T02:30:00+01:00", "to", now.toString()),
				Map.of("from", "2026-06-01T10:00:00+01:00", "to", now.toString()),
				Map.of("from", now.toString(), "to", now.toString()), Map.of("range", "year"),
				Map.of("metric", "not-a-metric"), Map.of("unknown", "value"))) {
			assertThrows(IllegalArgumentException.class, () -> HistorySelection.parse("Room", invalid, now, false));
		}
		assertThrows(IllegalArgumentException.class, () -> HistorySelection.parse("Room",
				Map.of("from", now.minus(Duration.ofDays(367)).toString(), "to", now.toString()), now, false));
	}

	@Test
	void testCursorBindsSourceMetricConcreteWindowAndAscendingWholeSecondPosition() {
		var parameters = new HashMap<>(Map.of("from", now.minusSeconds(300).toString(), "to", now.toString()));
		var selection = HistorySelection.parse("Room", parameters, now, false);
		String token = selection.encode(new MeasurementHistoryCursor(selection.window(), now.minusSeconds(10)));
		parameters.put("cursor", token);
		assertEquals(now.minusSeconds(10), HistorySelection.parse("Room", parameters, now.plusSeconds(60), false).cursor().after());
		assertThrows(IllegalArgumentException.class, () -> HistorySelection.parse("room", parameters, now, false));
		parameters.put("metric", "humidity");
		assertThrows(IllegalArgumentException.class, () -> HistorySelection.parse("Room", parameters, now, false));
		parameters.remove("metric");
		parameters.put("to", now.plusSeconds(1).toString());
		assertThrows(IllegalArgumentException.class, () -> HistorySelection.parse("Room", parameters, now, false));
		assertThrows(IllegalArgumentException.class, () -> HistorySelection.parse("Room", Map.of("cursor", token), now, false));
		parameters.put("cursor", "x".repeat(1025));
		assertThrows(IllegalArgumentException.class, () -> HistorySelection.parse("Room", parameters, now, false));
	}

	@Test
	void testAllSevenExplicitPeriodsAreBoundedAndNeverSilentlyCoarsened() {
		for (String period : java.util.List.of("minute", "hour", "day", "week", "month", "quarter", "year")) {
			var selected = HistorySelection.parse("Room", Map.of("range", "1h", "period", period), now, true);
			assertEquals(period, selected.period().name().toLowerCase(java.util.Locale.ROOT));
			assertTrue(selected.period().spans(selected.window()).size() <= 600);
		}
		assertThrows(MeasurementBucketLimitException.class,
				() -> HistorySelection.parse("Room", Map.of("period", "minute"), now, true));
		assertThrows(IllegalArgumentException.class,
				() -> HistorySelection.parse("Room", Map.of("period", "raw"), now, true));
		assertThrows(IllegalArgumentException.class,
				() -> HistorySelection.parse("Room", Map.of("period", "day"), now, false));
	}

	@Test
	void testInvalidFiltersNeverReachReadCapacityOrRepositoryAndMetricChangesAreExplicit() {
		var reads = mock(ReadMeasurements.class);
		var service = new ReadHistoricalMeasurements(reads, Clock.fixed(now, ZoneOffset.UTC), Duration.ofMinutes(5));
		assertThrows(IllegalArgumentException.class, () -> service.load("Room", Map.of("metric", "<private-invalid>"), false));
		verifyNoInteractions(reads);
		assertNotEquals(MeasurementMetric.TEMPERATURE,
				HistorySelection.parse("Room", Map.of("metric", "humidity"), now, false).metric());
	}
}
