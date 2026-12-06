package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.validation.BeanPropertyBindingResult;

import nl.tufa.poc.bme680.controller.Bme680Controller;
import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementException;
import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;
import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException;
import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;
import nl.tufa.poc.bme680.routes.MqttMeasurementSource;
import nl.tufa.poc.bme680.services.Bme680Mapper;
import nl.tufa.poc.bme680.services.Bme680Service;
import tools.jackson.databind.json.JsonMapper;

class MeasurementIngestionTest {
	private static final Instant NOW = Instant.parse("2026-12-06T12:00:00.123Z");
	private final JsonMapper json = JsonMapper.builder().build();
	private final Bme680Mapper mapper = new Bme680Mapper();

	@Test
	void testCanonicalAndMissingUnitsPreserveExactDecimalsAndHttpNameFallback() {
		var dto = payload();
		dto.getStation().setId(null);
		var mapped = mapper.map(dto, NOW);
		assertEquals("room", mapped.deviceId());
		assertEquals(new BigDecimal("21.123456"), mapped.temperature());
		assertEquals(new BigDecimal("1013.890000"), mapped.airPressure());
		assertEquals(Instant.ofEpochSecond(dto.getTimestamp()), mapped.measuredAt());
		assertEquals(NOW, mapped.receivedAt());
		dto.getMeasurement().getTemperature().setUnit(null);
		assertEquals(mapped, mapper.map(dto, NOW));
	}

	@Test
	void testMissingStructureNumbersUnitsAndInvalidPrecisionRejectBeforeStorage() {
		var mutations = java.util.List.<java.util.function.Consumer<Bme680MeasurementDto>>of(
				dto -> dto.setStation(null),
				dto -> dto.setMeasurement(null),
				dto -> dto.getStation().setPower(null),
				dto -> dto.getStation().getPower().setVoltage(null),
				dto -> dto.getMeasurement().setHumidity(null),
				dto -> dto.getMeasurement().getGasResistance().setValue(null),
				dto -> dto.getMeasurement().getAirPressure().setUnit("Pa"),
				dto -> dto.getMeasurement().getTemperature().setUnit(""),
				dto -> dto.getMeasurement().getTemperature().setValue(new BigDecimal("21.1234567")),
				dto -> dto.getMeasurement().getHumidity().setValue(new BigDecimal("100.01")),
				dto -> dto.getMeasurement().getAirPressure().setValue(BigDecimal.ZERO),
				dto -> dto.getMeasurement().getGasResistance().setValue(new BigDecimal("-1")),
				dto -> dto.getStation().getPower().setVoltage(new BigDecimal("5.001")));
		for (var mutation : mutations) {
			var dto = payload();
			mutation.accept(dto);
			var repository = mock(MeasurementRepository.class);
			assertThrows(InvalidMeasurementException.class, () -> service(repository).registerMeasurement(dto));
			org.mockito.Mockito.verifyNoInteractions(repository);
		}
	}

	@Test
	void testBothIngressesRejectFractionalOverflowAndNonNumericTimestamps() {
		for (String timestamp : new String[] {"1795478400.5", "1795478400.0", "9223372036854775808", "\"1795478400\""}) {
			assertThrows(tools.jackson.core.JacksonException.class,
					() -> json.readValue("{\"timestamp\":" + timestamp + "}", Bme680MeasurementDto.class));
		}
	}

	@Test
	void testMqttBindingPrecedesNormalizationAndAllowsHyphenatedDeviceId() {
		var dto = payload();
		var bound = MqttMeasurementSource.bind("sensors/living-room/measur", "sensors/living-room/measur", dto);
		var measurement = mapper.map(bound, NOW);
		assertEquals("living-room", measurement.deviceId());
		assertEquals("living-room", measurement.stationName());
	}

	@Test
	void testHttpWaitsForCommittedRepositoryOutcomeAndDoesNotCacheFailures() throws Exception {
		var repository = mock(MeasurementRepository.class);
		var entered = new CountDownLatch(1);
		var committed = new CountDownLatch(1);
		when(repository.store(any())).thenAnswer(invocation -> {
			entered.countDown();
			if (!committed.await(5, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Test did not release commit");
			}
			return StoreResult.STORED;
		});
		var controller = new Bme680Controller(service(repository));
		var dto = payload();
		try (var executor = Executors.newSingleThreadExecutor()) {
			var response = executor.submit(() -> controller.receiveMeasurement(dto, binding(dto)));
			try {
				org.junit.jupiter.api.Assertions.assertTrue(entered.await(5, TimeUnit.SECONDS));
				assertFalse(response.isDone(), "HTTP must wait for repository commit outcome");
			} finally {
				committed.countDown();
			}
			assertEquals("success", response.get(5, TimeUnit.SECONDS).getBody());
		}
		doThrow(new DataAccessResourceFailureException("test-only failure")).when(repository).store(any());
		var failure = assertThrows(MeasurementStorageException.class,
				() -> controller.receiveMeasurement(dto, binding(dto)));
		assertEquals(503, controller.storageFailed(failure).getStatusCode().value());
		doReturn(StoreResult.DUPLICATE, StoreResult.CONFLICT).when(repository).store(any());
		assertEquals("success", controller.receiveMeasurement(dto, binding(dto)).getBody());
		assertEquals(409, controller.receiveMeasurement(dto, binding(dto)).getStatusCode().value());
		verify(repository, org.mockito.Mockito.times(4)).store(any());
	}

	private Bme680Service service(MeasurementRepository repository) {
		return new Bme680Service(mapper,
				new MeasurementTimePolicy(Instant.parse("2020-01-01T00:00:00Z"), Duration.ofMinutes(1)),
				Clock.fixed(NOW, ZoneOffset.UTC), new StoreMeasurement(repository));
	}

	@Test
	void testMqttEntryUsesBoundedRetriesWithoutRecapturingReceiptTime() {
		var rows = mock(MeasurementRepository.class);
		var clock = mock(Clock.class);
		when(clock.instant()).thenReturn(NOW);
		when(rows.store(any())).thenThrow(new IllegalStateException("transient"))
				.thenThrow(new IllegalStateException("transient")).thenReturn(StoreResult.STORED);
		var waits = new java.util.ArrayList<Duration>();
		var storage = new StoreMeasurement(rows, failure -> true, waits::add);
		var service = new Bme680Service(mapper,
				new MeasurementTimePolicy(Instant.parse("2020-01-01T00:00:00Z"), Duration.ofMinutes(1)), clock, storage);
		assertEquals(StoreResult.STORED, service.registerMqttMeasurement(payload()));
		verify(clock).instant();
		var attempts = org.mockito.ArgumentCaptor.forClass(nl.tufa.poc.bme680.measurement.domain.model.Measurement.class);
		verify(rows, org.mockito.Mockito.times(3)).store(attempts.capture());
		var original = attempts.getAllValues().getFirst();
		for (var attempt : attempts.getAllValues()) {
			org.junit.jupiter.api.Assertions.assertSame(original, attempt);
			assertEquals(NOW, attempt.receivedAt());
		}
		assertEquals(java.util.List.of(Duration.ofMillis(100), Duration.ofMillis(500)), waits);
	}

	private static BeanPropertyBindingResult binding(Bme680MeasurementDto dto) {
		return new BeanPropertyBindingResult(dto, "measurement");
	}

	private Bme680MeasurementDto payload() {
		return json.readValue("""
				{"timestamp":1795478400, "station":{"id":"room1","name":"room","power":{"voltage":3.836}},
				 "measurement":{"temperature":{"value":21.123456,"unit":"C"},
				 "airPressure":{"value":1013.890,"unit":"hPa"}, "humidity":{"value":50.1,"unit":"%"},
				 "gasResistance":{"value":1146.9,"unit":"kOhm"}}}
				""", Bme680MeasurementDto.class);
	}
}
