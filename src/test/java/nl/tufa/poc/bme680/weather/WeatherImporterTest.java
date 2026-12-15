package nl.tufa.poc.bme680.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.weather.application.WeatherImporter;
import nl.tufa.poc.bme680.weather.application.WeatherImporter.Outcome;
import nl.tufa.poc.bme680.weather.domain.model.StoredWeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherHistoryPage;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportLease;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow.Kind;
import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherSource;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadClient;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure.Reason;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;

class WeatherImporterTest {
	private static final Instant NOW = Instant.parse("2026-01-01T12:20:00Z");
	private final WeatherReadClient client = mock(WeatherReadClient.class);
	private final WeatherRepository repository = mock(WeatherRepository.class);
	private final WeatherImportControl control = mock(WeatherImportControl.class);
	private final WeatherImporter importer = new WeatherImporter(client, repository, control, Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void testNoAdmissionMeansNoNetworkOrObservationWrites() {
		when(control.claim(NOW)).thenReturn(Optional.empty());
		assertEquals(Outcome.NO_WORK, importer.runOnce());
		verifyNoInteractions(client, repository);
	}

	@Test
	void testSuccessfulImportTracksSourceTimeSeparatelyFromSuccessfulImportTime() {
		var lease = lease(Kind.LIVE);
		var row = sample(lease.window().from());
		when(control.claim(NOW)).thenReturn(Optional.of(lease));
		when(client.read(lease.window().from(), lease.window().to())).thenReturn(List.of(row));
		assertEquals(Outcome.IMPORTED, importer.runOnce());
		verify(repository).store(row);
		verify(control).complete(lease, NOW, row.measuredAt(), false);
	}

	@Test
	void testEmptySuccessfulResponseDoesNotInventFreshMeasurement() {
		var lease = lease(Kind.LIVE);
		when(control.claim(NOW)).thenReturn(Optional.of(lease));
		when(client.read(any(), any())).thenReturn(List.of());
		assertEquals(Outcome.IMPORTED, importer.runOnce());
		verify(control).complete(lease, NOW, null, false);
		verifyNoInteractions(repository);
	}

	@Test
	void testRetryAfterAndAuthenticationStopArePassedToDurableControl() {
		var lease = lease(Kind.LIVE);
		when(control.claim(NOW)).thenReturn(Optional.of(lease));
		when(client.read(any(), any())).thenThrow(new WeatherReadFailure(Reason.REMOTE, NOW.plusSeconds(7200), 406));
		assertEquals(Outcome.FAILED, importer.runOnce());
		verify(control).failed(lease, NOW, "REMOTE_HTTP_406", NOW.plusSeconds(7200), false);
		doThrow(new WeatherReadFailure(Reason.AUTHENTICATION, null, 403)).when(client).read(any(), any());
		assertEquals(Outcome.FAILED, importer.runOnce());
		verify(control).failed(lease, NOW, "AUTHENTICATION_HTTP_403", null, true);
		verifyNoInteractions(repository);
	}

	@Test
	void testPartialStorageFailureCannotAdvanceCheckpoint() {
		var lease = lease(Kind.LIVE);
		var first = sample(lease.window().from());
		var second = sample(first.measuredAt().plusSeconds(1));
		when(control.claim(NOW)).thenReturn(Optional.of(lease));
		when(client.read(any(), any())).thenReturn(List.of(first, second));
		doThrow(new WeatherPersistenceFailure()).when(repository).store(second);
		assertEquals(Outcome.FAILED, importer.runOnce());
		verify(repository).store(first);
		verify(control, never()).complete(any(), any(), any(), eq(false));
		verify(control).failed(lease, NOW, "STORAGE", null, false);
	}

	@Test
	void testCompleteLocalRepairSkipsNetworkButIncompleteRepairFetches() {
		var lease = lease(Kind.REPAIR);
		var row = sample(lease.window().from());
		when(control.claim(NOW)).thenReturn(Optional.of(lease));
		when(repository.history(lease.window().from(), lease.window().to(), null, 145))
				.thenReturn(new WeatherHistoryPage(List.of(new StoredWeatherObservation(WeatherSource.ROTTERDAM, row, null, Map.of())), null));
		assertEquals(Outcome.SKIPPED, importer.runOnce());
		verifyNoInteractions(client);
		verify(control).complete(lease, NOW, null, true);
		when(repository.history(any(), any(), any(), eq(145))).thenReturn(new WeatherHistoryPage(List.of(), null));
		when(client.read(any(), any())).thenReturn(List.of(row));
		assertEquals(Outcome.IMPORTED, importer.runOnce());
		verify(repository).store(row);
	}

	@Test
	void testNoOverlapOrGrowingWorkerQueue() throws Exception {
		var lease = lease(Kind.LIVE);
		var entered = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		when(control.claim(NOW)).thenReturn(Optional.of(lease));
		when(client.read(any(), any())).thenAnswer(invocation -> {
			entered.countDown();
			assertTrue(release.await(5, TimeUnit.SECONDS));
			return List.of();
		});
		try (var executor = Executors.newSingleThreadExecutor()) {
			var first = executor.submit(importer::runOnce);
			try {
				assertTrue(entered.await(5, TimeUnit.SECONDS));
				assertEquals(Outcome.BUSY, importer.runOnce());
			} finally {
				release.countDown();
			}
			assertEquals(Outcome.IMPORTED, first.get(5, TimeUnit.SECONDS));
		}
	}

	@Test
	void testInterruptedOrExpiredWorkerDoesNotFetch() {
		Thread.currentThread().interrupt();
		try {
			assertEquals(Outcome.NO_WORK, importer.runOnce());
		} finally {
			Thread.interrupted();
		}
		var expired = new WeatherImportLease("expired", lease(Kind.LIVE).window(), NOW);
		when(control.claim(NOW)).thenReturn(Optional.of(expired));
		assertEquals(Outcome.FAILED, importer.runOnce());
		verifyNoInteractions(client, repository);
	}

	private WeatherImportLease lease(Kind kind) {
		var from = NOW.minusSeconds(1200);
		return new WeatherImportLease("test-lease", new WeatherImportWindow(kind, from, from.plusSeconds(600), true),
				NOW.plusSeconds(600));
	}

	private WeatherObservation sample(Instant measuredAt) {
		var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
		for (var parameter : WeatherParameter.values()) {
			values.put(parameter, new WeatherValue(BigDecimal.ONE, Status.PRESENT));
		}
		return new WeatherObservation(WeatherSource.ROTTERDAM.stationId(), measuredAt, NOW, values);
	}
}
