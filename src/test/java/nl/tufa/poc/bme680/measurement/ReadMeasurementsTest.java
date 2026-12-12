package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.measurement.application.MeasurementReadException;
import nl.tufa.poc.bme680.measurement.application.MeasurementReadException.Reason;
import nl.tufa.poc.bme680.measurement.application.MeasurementSourceNotFoundException;
import nl.tufa.poc.bme680.measurement.application.MeasurementWindowLimitException;
import nl.tufa.poc.bme680.measurement.application.MeasurementAggregationLimitException;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;

class ReadMeasurementsTest {
	private static final Instant START = Instant.parse("2025-01-01T00:00:00Z");

	@Test
	void testWindowCursorAndSourceValidationPrecedeRepositoryAccess() {
		var repository = mock(MeasurementReadRepository.class);
		var reads = new ReadMeasurements(repository);
		var window = new MeasurementWindow("Room-A", START, START.plusSeconds(60));
		assertThrows(IllegalArgumentException.class, () -> reads.latest("invalid/source"));
		assertThrows(IllegalArgumentException.class, () -> reads.sources(""));
		assertThrows(IllegalArgumentException.class, () -> new MeasurementWindow("a", START, START));
		assertThrows(IllegalArgumentException.class,
				() -> new MeasurementWindow("a", START, START.plus(Duration.ofDays(366)).plusNanos(1)));
		assertThrows(IllegalArgumentException.class, () -> new MeasurementHistoryCursor(window, START.minusSeconds(1)));
		assertThrows(IllegalArgumentException.class, () -> new MeasurementHistoryCursor(window, window.to()));
		assertThrows(IllegalArgumentException.class, () -> new MeasurementHistoryCursor(window, START.plusNanos(1)));
		var other = new MeasurementWindow("room-a", START, window.to());
		assertThrows(IllegalArgumentException.class, () -> reads.history(other, new MeasurementHistoryCursor(window, START)));
		assertEquals(Duration.ofDays(366), Duration.between(START,
				new MeasurementWindow("a", START, START.plus(Duration.ofDays(366))).to()));
		verifyNoInteractions(repository);
	}

	@Test
	void testReadFailureHasFixedMessageAndPermitsAreReleasedForEveryOutcome() {
		var repository = mock(MeasurementReadRepository.class);
		var reads = new ReadMeasurements(repository);
		when(repository.latest("room")).thenThrow(new IllegalStateException("private database diagnostics"))
				.thenReturn(Optional.empty(), Optional.of(MeasurementSamples.reading("room")));
		var failure = assertThrows(MeasurementReadException.class, () -> reads.latest("room"));
		assertEquals(Reason.STORAGE, failure.getReason());
		assertFalse(failure.getMessage().contains("private"));
		assertThrows(MeasurementSourceNotFoundException.class, () -> reads.latest("room"));
		assertEquals("room", reads.latest("room").deviceId());
		var window = new MeasurementWindow("room", START, START.plusSeconds(60));
		when(repository.history(window, null)).thenThrow(new MeasurementWindowLimitException());
		assertThrows(MeasurementWindowLimitException.class, () -> reads.history(window, null));
		when(repository.series(window, Duration.ofMinutes(5))).thenThrow(new MeasurementAggregationLimitException());
		assertThrows(MeasurementAggregationLimitException.class, () -> reads.series(window, Duration.ofMinutes(5)));
		assertEquals("room", reads.latest("room").deviceId());
	}

	@Test
	void testInterruptedAdmissionDoesNotAcquireConnectionAndRetainsInterruptFlag() {
		var repository = mock(MeasurementReadRepository.class);
		var reads = new ReadMeasurements(repository);
		try {
			Thread.currentThread().interrupt();
			assertEquals(Reason.INTERRUPTED,
					assertThrows(MeasurementReadException.class, () -> reads.sources(null)).getReason());
			assertTrue(Thread.currentThread().isInterrupted());
		} finally {
			Thread.interrupted();
		}
		verifyNoInteractions(repository);
	}

	@Test
	void testInterruptDuringRepositoryCallReleasesPermitWithoutRetry() {
		var repository = mock(MeasurementReadRepository.class);
		var reads = new ReadMeasurements(repository);
		when(repository.latest("room")).thenAnswer(invocation -> {
			Thread.currentThread().interrupt();
			return Optional.of(MeasurementSamples.reading("room"));
		});
		try {
			assertEquals(Reason.INTERRUPTED,
					assertThrows(MeasurementReadException.class, () -> reads.latest("room")).getReason());
			assertTrue(Thread.currentThread().isInterrupted());
		} finally {
			Thread.interrupted();
		}
		doReturn(Optional.of(MeasurementSamples.reading("room"))).when(repository).latest("room");
		assertEquals("room", reads.latest("room").deviceId());
	}

	@Test
	void testThirdConcurrentReadIsRejectedWithoutQueueAndReleasedSlotsCanBeReused() throws Exception {
		var repository = mock(MeasurementReadRepository.class);
		var reads = new ReadMeasurements(repository);
		var entered = new CountDownLatch(2);
		var release = new CountDownLatch(1);
		when(repository.latest(any())).thenAnswer(invocation -> {
			entered.countDown();
			assertTrue(release.await(10, TimeUnit.SECONDS));
			return Optional.of(MeasurementSamples.reading("room"));
		});
		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> reads.latest("room"));
			var second = executor.submit(() -> reads.latest("room"));
			try {
				assertTrue(entered.await(10, TimeUnit.SECONDS));
				assertEquals(Reason.CAPACITY,
						assertThrows(MeasurementReadException.class, () -> reads.sources(null)).getReason());
				var window = new MeasurementWindow("room", START, START.plusSeconds(60));
				assertEquals(Reason.CAPACITY, assertThrows(MeasurementReadException.class,
						() -> reads.series(window, Duration.ofMinutes(5))).getReason());
				assertEquals(Reason.CAPACITY, assertThrows(MeasurementReadException.class,
						() -> reads.periods(window, MeasurementBucketPeriod.MINUTE, Duration.ofMinutes(5))).getReason());
			} finally {
				release.countDown();
			}
			assertEquals("room", first.get(10, TimeUnit.SECONDS).deviceId());
			assertEquals("room", second.get(10, TimeUnit.SECONDS).deviceId());
		}
		assertEquals("room", reads.latest("room").deviceId());
	}

	@Test
	void testResultCollectionsCannotBeMutatedAfterConstruction() {
		var original = new ArrayList<Measurement>(List.of(MeasurementSamples.reading("room")));
		var page = new MeasurementSourcePage(original, null);
		original.clear();
		assertEquals(1, page.sources().size());
		assertThrows(UnsupportedOperationException.class, () -> page.sources().clear());
	}
}
