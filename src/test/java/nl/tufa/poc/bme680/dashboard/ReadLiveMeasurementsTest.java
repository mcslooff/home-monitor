package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.LiveReadingView;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.application.MeasurementReadException;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;

class ReadLiveMeasurementsTest {
	private final Instant now = Instant.parse("2026-12-13T10:00:00Z");
	private final ReadMeasurements reads = mock(ReadMeasurements.class);
	private final Clock clock = mock(Clock.class);

	@Test
	void testOneClockAndOneBoundedReadDescribeFreshBoundaryStaleBacklogAndFuture() {
		when(clock.instant()).thenReturn(now);
		var boundary = row(now.minusSeconds(300), now);
		var backlog = row(now.minusSeconds(301), now);
		var future = row(now.plusSeconds(5), now);
		when(reads.sources("A")).thenReturn(new MeasurementSourcePage(List.of(boundary, backlog, future), "Z"));
		var page = new ReadLiveMeasurements(reads, clock, Duration.ofMinutes(5)).sources("A");
		assertEquals(now, page.calculatedAt());
		assertEquals("Z", page.nextAfter());
		assertFalse(page.readings().get(0).stale());
		assertTrue(page.readings().get(1).stale());
		assertEquals(301, page.readings().get(1).age().toSeconds());
		assertTrue(page.readings().get(2).future());
		assertEquals(Duration.ZERO, page.readings().get(2).age());
		assertFalse(page.readings().get(2).stale());
		verify(clock).instant();
		verify(reads).sources("A");
	}

	@Test
	void testDetailUsesLatestReadAndFormatsUnitsWithoutChangingStoredPrecision() {
		when(clock.instant()).thenReturn(now);
		var row = row(now.minusSeconds(12), now);
		when(reads.latest("room")).thenReturn(row);
		var page = new ReadLiveMeasurements(reads, clock, Duration.ofMinutes(5)).source("room");
		var view = LiveReadingView.from(page.readings().getFirst());
		assertEquals("21.12", view.temperature());
		assertEquals("45.68", view.humidity());
		assertEquals("1013.25", view.pressure());
		assertEquals("12.35", view.gas());
		assertEquals("3.457", view.battery());
		assertEquals("13-12-2026 10:59:48.000 +01:00", view.measuredLabel());
		assertEquals(now.toString(), view.receivedAt());
		assertEquals(new BigDecimal("21.125000"), row.temperature());
		assertEquals(8, view.calculated().size());
		assertEquals("Humidex", view.calculated().get(5).label());
		assertEquals("index", view.calculated().get(5).unit());
		assertEquals("kJ/kg droge lucht", view.calculated().get(2).unit());
	}

	@Test
	void testEmptyIsSuccessButStorageFailureIsNotAnEmptyOrNewSuccessfulRefresh() {
		when(clock.instant()).thenReturn(now);
		when(reads.sources(null)).thenReturn(new MeasurementSourcePage(List.of(), null));
		var service = new ReadLiveMeasurements(reads, clock, Duration.ofSeconds(1));
		assertTrue(service.sources(null).readings().isEmpty());
		when(reads.sources(null)).thenThrow(new MeasurementReadException(MeasurementReadException.Reason.STORAGE, null));
		assertThrows(MeasurementReadException.class, () -> service.sources(null));
	}

	@Test
	void testStaleDurationMustBePositiveAndCanBeConfigured() {
		for (Duration invalid : List.of(Duration.ZERO, Duration.ofSeconds(-1))) {
			assertThrows(IllegalArgumentException.class, () -> new ReadLiveMeasurements(reads, clock, invalid));
		}
		assertThrows(IllegalArgumentException.class, () -> new ReadLiveMeasurements(reads, clock, null));
		when(clock.instant()).thenReturn(now);
		when(reads.latest("room")).thenReturn(row(now.minusSeconds(2), now));
		assertTrue(new ReadLiveMeasurements(reads, clock, Duration.ofSeconds(1)).source("room").readings().getFirst().stale());
	}

	private Measurement row(Instant measuredAt, Instant receivedAt) {
		return new Measurement("room", "Living_room", measuredAt, receivedAt, new BigDecimal("21.125"),
				new BigDecimal("45.675"), new BigDecimal("1013.25"), new BigDecimal("12.3456"), new BigDecimal("3.456789"));
	}
}
