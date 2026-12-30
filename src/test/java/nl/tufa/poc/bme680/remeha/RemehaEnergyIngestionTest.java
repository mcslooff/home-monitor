package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.application.RemehaEnergyIngestion;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;

class RemehaEnergyIngestionTest {
	private static final Instant NOW = Instant.parse("2026-12-30T00:30:00Z");
	private final RemehaEnergyRepository repository = mock(RemehaEnergyRepository.class);
	private final RemehaEnergyClient client = mock(RemehaEnergyClient.class);
	private final RemehaEnergyIngestion service = new RemehaEnergyIngestion(repository, client);

	@Test
	void testOnlyExplicitTrueCapabilityPlansWorkAcrossAllAppliances() {
		var dashboard = new RemehaResponseReader().dashboard("""
				{"appliances":[{"applianceId":"no-flag"},{"applianceId":"false","capabilityEnergyConsumption":false},
				{"applianceId":"null","capabilityEnergyConsumption":null},{"applianceId":"b","capabilityEnergyConsumption":true},
				{"applianceId":"a","capabilityEnergyConsumption":true}]}
				""".getBytes(StandardCharsets.UTF_8), NOW);
		var schedules = new ArrayList<RemehaEnergyRepository.Schedule>();
		when(repository.schedules("fixture", List.of("a", "b"))).thenAnswer(call -> List.copyOf(schedules));
		for (String appliance : List.of("a", "b")) {
			for (var granularity : Granularity.values()) {
				var request = service.plan("fixture", dashboard, NOW).orElseThrow();
				assertEquals(appliance, request.applianceId());
				assertEquals(granularity, request.granularity());
				schedules.add(new RemehaEnergyRepository.Schedule(appliance, granularity, NOW.plusSeconds(900)));
			}
		}
		assertTrue(service.plan("fixture", dashboard, NOW).isEmpty());
		verifyNoInteractions(client);
	}

	@Test
	void testUnsupportedAndEmptyDashboardsNeverCreateZeroConsumption() {
		for (String json : List.of("{\"appliances\":[]}", "{\"appliances\":[{\"applianceId\":\"fixture\"}]}")) {
			var dashboard = new RemehaResponseReader().dashboard(json.getBytes(StandardCharsets.UTF_8), NOW);
			assertTrue(service.plan("fixture", dashboard, NOW).isEmpty());
		}
		verifyNoInteractions(repository, client);
	}

	@Test
	void testUtcWindowsCoverYearMonthLeapAndDstBoundariesWithoutLocalZRelabelling() {
		for (Instant time : List.of(NOW, Instant.parse("2024-02-29T23:59:59Z"),
				Instant.parse("2026-03-29T01:30:00Z"), Instant.parse("2026-10-25T01:30:00Z"))) {
			for (var granularity : Granularity.values()) {
				var request = RemehaEnergyRequest.recent("fixture", "appliance", granularity, time);
				assertTrue(request.from().isBefore(time));
				assertTrue(time.isBefore(request.to()));
				assertEquals(0, request.from().getEpochSecond() % 86400);
				assertEquals(0, request.to().getEpochSecond() % 86400);
				if (granularity == Granularity.DAILY) {
					assertEquals(Duration.ofDays(3), Duration.between(request.from(), request.to()));
				}
			}
		}
		var january = Instant.parse("2027-01-01T00:01:00Z");
		assertEquals(Instant.parse("2026-11-01T00:00:00Z"),
				RemehaEnergyRequest.recent("fixture", "appliance", Granularity.MONTHLY, january).from());
		assertEquals(Instant.parse("2028-01-01T00:00:00Z"),
				RemehaEnergyRequest.recent("fixture", "appliance", Granularity.YEARLY, january).to());
		assertThrows(IllegalArgumentException.class, () -> new RemehaEnergyRequest("fixture", "appliance",
				Granularity.DAILY, NOW, NOW.plus(Duration.ofDays(8))));
	}

	@Test
	void testEmptyAndFailedResponsesRemainDistinctWithoutRetry() {
		var request = RemehaEnergyRequest.recent("fixture", "appliance", Granularity.DAILY, NOW);
		when(client.energy("fixture-token", request)).thenReturn(new RemehaEnergyResponse(
				nl.tufa.poc.bme680.remeha.domain.model.RemehaField.missing(),
				nl.tufa.poc.bme680.remeha.domain.model.RemehaField.nullValue(), List.of()));
		var empty = service.fetch("fixture-token", request, NOW);
		assertTrue(empty.response().data().isEmpty());
		assertNull(empty.failure());
		doThrow(new RemehaCollectionFailure(Reason.RATE_LIMIT, NOW.plusSeconds(3600))).when(client).energy(any(), any());
		var failed = service.fetch("fixture-token", request, NOW);
		assertNull(failed.response());
		assertEquals(Reason.RATE_LIMIT, failed.failure());
		assertEquals(NOW.plusSeconds(3600), failed.retryAt());
		org.mockito.Mockito.verify(client, org.mockito.Mockito.times(2)).energy(any(), any());
	}

	@Test
	void testPeriodRangeAndEquivalentOffsetDuplicatesAreBoundedWithoutAssumingMidnight() {
		var request = RemehaEnergyRequest.recent("fixture", "appliance", Granularity.DAILY, NOW);
		var reader = new RemehaResponseReader();
		var response = reader.energy("""
				{"data":[{"timeStamp":"2026-12-29T00:00:00+02:00","heatingEnergyConsumed":0.000000000000000001}]}
				""".getBytes(StandardCharsets.UTF_8));
		var attempt = new RemehaEnergyAttempt(request, NOW, response, null, null);
		assertFalse(attempt.response().data().getFirst().timeStamp().sentinel());
		var duplicate = new RemehaEnergyResponse(response.startDateTimeUsed(), response.endDateTimeUsed(),
				List.of(response.data().getFirst(), response.data().getFirst()));
		assertThrows(IllegalArgumentException.class, () -> new RemehaEnergyAttempt(request, NOW, duplicate, null, null));
		var old = reader.energy("{\"data\":[{\"timeStamp\":\"2020-01-01T00:00:00Z\"}]}".getBytes(StandardCharsets.UTF_8));
		assertThrows(IllegalArgumentException.class, () -> new RemehaEnergyAttempt(request, NOW, old, null, null));
	}
}
