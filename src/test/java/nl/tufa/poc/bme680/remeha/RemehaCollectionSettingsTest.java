package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.application.RemehaEnergyIngestion;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionEvents;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;

class RemehaCollectionSettingsTest {
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");
	private final RemehaCollectionSettings policy = RemehaCollectionSettings.defaults();

	@Test
	void testDefaultsAndProviderHistoryCaps() {
		assertEquals(10, policy.dashboardMinutes());
		assertEquals(Duration.ofHours(1), policy.interval(Granularity.DAILY));
		assertEquals(Duration.ofDays(1), policy.interval(Granularity.MONTHLY));
		assertEquals(Duration.ofDays(1), policy.interval(Granularity.YEARLY));
		assertEquals(NOW.minusSeconds(3600), policy.effectiveNow(NOW));
		assertEquals(Instant.parse("2026-12-16T00:00:00Z"),
				policy.request("fixture", "a", Granularity.DAILY, null, NOW).orElseThrow().from());
		assertEquals(Instant.parse("2025-07-01T00:00:00Z"),
				policy.request("fixture", "a", Granularity.MONTHLY, null, NOW).orElseThrow().from());
		assertThrows(IllegalArgumentException.class, () -> new RemehaCollectionSettings(0, 10, 60, 1440, 1440, 60, 16, 18));
		assertThrows(IllegalArgumentException.class, () -> new RemehaCollectionSettings(0, 10, 60, 1440, 1440, 60, 15, 19));
		assertThrows(IllegalArgumentException.class, () -> new RemehaCollectionSettings(0, 0, 60, 1440, 1440, 60, 15, 18));
		assertThrows(IllegalArgumentException.class, () -> new RemehaCollectionSettings(0, 10, 59, 1440, 1440, 60, 15, 18));
		assertThrows(IllegalArgumentException.class, () -> new RemehaCollectionSettings(0, 10, 60, 1440, 1440, 59, 15, 18));
	}

	@Test
	void testHistoryIsChunkedAndFinalizedBucketsAreNotRequestedAgain() {
		for (var granularity : Granularity.values()) {
			Instant cursor = null;
			var request = policy.request("fixture", "a", granularity, cursor, NOW).orElseThrow();
			var boundary = policy.nextBucket(granularity, request.from());
			assertFalse(request.to().isAfter(boundary));
			if (granularity != Granularity.YEARLY) {
				assertEquals(boundary.minusSeconds(1), request.to());
				var finalized = policy.finalizedUntil(attempt(request, NOW, false));
				assertEquals(boundary, finalized);
				var next = policy.request("fixture", "a", granularity, finalized, NOW).orElseThrow();
				assertEquals(boundary, next.from());
				assertTrue(next.from().isAfter(request.from()));
			} else {
				assertEquals(request.from(), policy.finalizedUntil(attempt(request, NOW, false)));
			}
		}
	}

	@Test
	void testDayMonthAndYearAreFinalizedOnlyAfterProcessingDelayAcrossNewYear() {
		var before = Instant.parse("2027-01-01T00:30:00Z");
		var after = Instant.parse("2027-01-01T01:30:00Z");
		for (var granularity : Granularity.values()) {
			var cursor = policy.bucketStart(granularity, Instant.parse("2026-12-31T12:00:00Z"));
			var pending = policy.request("fixture", "a", granularity, cursor, before).orElseThrow();
			assertEquals(cursor, pending.from());
			assertEquals(cursor, policy.finalizedUntil(attempt(pending, before, false)));
			var closing = policy.request("fixture", "a", granularity, cursor, after).orElseThrow();
			var finalized = policy.finalizedUntil(attempt(closing, after, false));
			assertEquals(Instant.parse("2027-01-01T00:00:00Z"), finalized);
			assertEquals(finalized, policy.request("fixture", "a", granularity, finalized, after).orElseThrow().from());
		}
	}

	@Test
	void testLeapMonthAndLongOutageRemainBoundedWithoutUnboundedBackfill() {
		var leapNow = Instant.parse("2024-03-01T02:00:00Z");
		var request = policy.request("fixture", "a", Granularity.MONTHLY, Instant.parse("2024-02-01T00:00:00Z"), leapNow).orElseThrow();
		assertEquals(Instant.parse("2024-02-29T23:59:59Z"), request.to());
		assertEquals(Instant.parse("2024-03-01T00:00:00Z"), policy.finalizedUntil(attempt(request, leapNow, false)));
		for (var granularity : List.of(Granularity.DAILY, Granularity.MONTHLY)) {
			assertEquals(policy.request("fixture", "a", granularity, null, NOW).orElseThrow().from(),
					policy.request("fixture", "a", granularity, Instant.parse("2020-01-01T00:00:00Z"), NOW).orElseThrow().from());
		}
	}

	@Test
	void testSuccessfulEmptyHistoryAdvancesWithoutInventingMeasurementsButFailuresDoNot() {
		var request = policy.request("fixture", "a", Granularity.DAILY, null, NOW).orElseThrow();
		var empty = attempt(request, NOW, true);
		assertTrue(empty.response().data().isEmpty());
		assertEquals(policy.nextBucket(Granularity.DAILY, request.from()), policy.finalizedUntil(empty));
		assertNull(policy.finalizedUntil(new RemehaEnergyAttempt(request, NOW, null, Reason.RESPONSE, null)));
		var current = policy.request("fixture", "a", Granularity.DAILY, policy.bucketStart(Granularity.DAILY, NOW), NOW).orElseThrow();
		assertEquals(current.from(), policy.finalizedUntil(attempt(current, NOW, true)));
	}

	@Test
	void testCurrentBucketWaitsForConfiguredIntervalAndPolicyChangesApplyWithoutRestart() {
		var repo = mock(RemehaEnergyRepository.class);
		var client = mock(RemehaEnergyClient.class);
		var reference = new AtomicReference<>(policy);
		var service = new RemehaEnergyIngestion(repo, client, RemehaCollectionEvents.NONE, reference::get);
		var dashboard = new RemehaResponseReader().dashboard("""
				{"appliances":[{"applianceId":"a","capabilityEnergyConsumption":true}]}
				""".getBytes(StandardCharsets.UTF_8), NOW);
		var schedules = java.util.Arrays.stream(Granularity.values()).map(g ->
				new RemehaEnergyRepository.Schedule("a", g, NOW.minusSeconds(1), NOW.minusSeconds(1800),
						policy.bucketStart(g, NOW), true)).toList();
		when(repo.schedules("fixture", List.of("a"))).thenReturn(schedules);
		assertTrue(service.plan("fixture", dashboard, NOW).isEmpty());
		assertEquals(Granularity.DAILY, service.plan("fixture", dashboard, NOW.plusSeconds(1800)).orElseThrow().granularity());
		reference.set(new RemehaCollectionSettings(1, 10, 120, 1440, 1440, 60, 15, 18));
		assertTrue(service.plan("fixture", dashboard, NOW.plusSeconds(1800)).isEmpty());
	}

	@Test
	void testNotYetReadyBucketDoesNotStarveOtherDueGranularities() {
		var repo = mock(RemehaEnergyRepository.class);
		var service = new RemehaEnergyIngestion(repo, mock(RemehaEnergyClient.class));
		var dashboard = new RemehaResponseReader().dashboard("""
				{"appliances":[{"applianceId":"a","capabilityEnergyConsumption":true}]}
				""".getBytes(StandardCharsets.UTF_8), NOW);
		when(repo.schedules("fixture", List.of("a"))).thenReturn(List.of(
				new RemehaEnergyRepository.Schedule("a", Granularity.DAILY, Instant.EPOCH, null,
						Instant.parse("2026-12-31T00:00:00Z"), false),
				new RemehaEnergyRepository.Schedule("a", Granularity.MONTHLY, Instant.EPOCH.plusSeconds(1)),
				new RemehaEnergyRepository.Schedule("a", Granularity.YEARLY, NOW.plusSeconds(3600))));
		assertEquals(Granularity.MONTHLY, service.plan("fixture", dashboard, NOW).orElseThrow().granularity());
	}

	private RemehaEnergyAttempt attempt(nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest request, Instant at, boolean empty) {
		String data = empty ? "" : "{\"timeStamp\":\"" + request.from() + "\",\"heatingEnergyConsumed\":1}";
		var response = new RemehaResponseReader().energy(("{\"data\":[" + data + "]}").getBytes(StandardCharsets.UTF_8));
		return new RemehaEnergyAttempt(request, at, response, null, null);
	}
}
