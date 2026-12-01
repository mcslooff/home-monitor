package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.controller.Bme680Controller;
import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementTimeException;
import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;
import nl.tufa.poc.bme680.model.Bme680Measurement;
import nl.tufa.poc.bme680.services.Bme680Mapper;
import nl.tufa.poc.bme680.services.Bme680Service;

class MeasurementIngestionTimeTest {
	@Test
	void testInvalidDeviceClockNeverReachesMapperOrQueueAndHttpReportsBadRequest() {
		var mapper = mock(Bme680Mapper.class);
		var now = Instant.parse("2026-12-01T12:00:00Z");
		var service = new Bme680Service(mapper,
				new MeasurementTimePolicy(Instant.parse("2020-01-01T00:00:00Z"), Duration.ofMinutes(1)),
				Clock.fixed(now, ZoneOffset.UTC));
		for (long timestamp : new long[] {0, 10, now.plusSeconds(61).getEpochSecond()}) {
			var dto = new Bme680MeasurementDto(timestamp, null, null);
			var failure = assertThrows(InvalidMeasurementTimeException.class, () -> service.registerMeasurement(dto));
			assertEquals(400, new Bme680Controller(service).invalidMeasurementTime(failure).getStatusCode().value());
		}
		verify(mapper, never()).map(any(), any());
	}

	@Test
	void testValidDelayedReadingUsesServerClockForReceiptAndKeepsDeviceTime() {
		var mapper = mock(Bme680Mapper.class);
		var now = Instant.parse("2026-12-01T12:00:00.123Z");
		var measured = Instant.parse("2026-11-22T14:40:59Z");
		var dto = new Bme680MeasurementDto(measured.getEpochSecond(), null, null);
		when(mapper.map(dto, now)).thenReturn(Bme680Measurement.builder()
				.deviceId("living-room").timestamp(Date.from(measured)).receivedAt(Date.from(now)).build());
		var service = new Bme680Service(mapper,
				new MeasurementTimePolicy(Instant.parse("2020-01-01T00:00:00Z"), Duration.ofMinutes(1)),
				Clock.fixed(now, ZoneOffset.UTC));
		service.registerMeasurement(dto);
		verify(mapper).map(dto, now);
		assertEquals(measured.getEpochSecond(), dto.getTimestamp());
	}
}
