package nl.tufa.poc.bme680.dashboard.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;

class DashboardConfigurationTest {
	@Test
	void testIndoorIdsAreExplicitExactAndOverridableIncludingEmptySelection() {
		var reads = mock(ReadMeasurements.class);
		var now = Instant.parse("2027-01-01T10:00:00Z");
		var clock = Clock.fixed(now, ZoneOffset.UTC);
		var row = new Measurement("living-room", "Untrusted_label", now, now, new BigDecimal("21"), new BigDecimal("50"),
				new BigDecimal("1013"), BigDecimal.TEN, new BigDecimal("3.3"));
		when(reads.latest("living-room")).thenReturn(row);
		var configuration = new DashboardConfiguration();
		for (String ids : new String[]{"", " ", "LIVING-ROOM", "another-room"}) {
			assertNull(configuration.liveMeasurements(reads, clock, Duration.ofMinutes(5), ids)
					.source("living-room").readings().getFirst().apparentTemperature());
		}
		var enabled = configuration.liveMeasurements(reads, clock, Duration.ofMinutes(5), " living-room , another-room, living-room ");
		assertEquals("steadman-indoor-v1", enabled.source("living-room").readings().getFirst().apparentTemperature().model().version());
		assertThrows(IllegalArgumentException.class,
				() -> configuration.liveMeasurements(reads, clock, Duration.ofMinutes(5), "living-room,not/a/device"));
	}
}
