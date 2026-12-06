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

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.controller.Bme680Controller;
import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementTimeException;
import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;
import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;
import nl.tufa.poc.bme680.services.Bme680Mapper;
import nl.tufa.poc.bme680.services.Bme680Service;

class MeasurementIngestionTimeTest {
	@Test
	void testInvalidDeviceClockNeverReachesMapperOrStorageAndHttpReportsBadRequest() {
		var mapper = mock(Bme680Mapper.class);
		var now = Instant.parse("2026-12-01T12:00:00Z");
		var service = new Bme680Service(mapper,
				new MeasurementTimePolicy(Instant.parse("2020-01-01T00:00:00Z"), Duration.ofMinutes(1)),
				Clock.fixed(now, ZoneOffset.UTC), new StoreMeasurement(mock(MeasurementRepository.class)));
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
		var measurement = MeasurementSamples.reading("living-room").toBuilder()
				.measuredAt(measured).receivedAt(now).build();
		when(mapper.map(dto, now)).thenReturn(measurement);
		var repository = mock(MeasurementRepository.class);
		when(repository.store(measurement)).thenReturn(StoreResult.STORED);
		var service = new Bme680Service(mapper,
				new MeasurementTimePolicy(Instant.parse("2020-01-01T00:00:00Z"), Duration.ofMinutes(1)),
				Clock.fixed(now, ZoneOffset.UTC), new StoreMeasurement(repository));
		assertEquals(StoreResult.STORED, service.registerMeasurement(dto));
		verify(mapper).map(dto, now);
		verify(repository).store(measurement);
		assertEquals(measured.getEpochSecond(), dto.getTimestamp());
	}
}
