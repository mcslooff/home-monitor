package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException;
import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException.Reason;
import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;

@Timeout(15)
class StorageRecoveryPolicyTest {
	@Test
	void testMqttMakesAtMostThreeAttemptsWithSameRecordAndExactBackoff() {
		var rows = mock(MeasurementRepository.class);
		var failure = new IllegalStateException("test transient failure");
		var waits = new ArrayList<Duration>();
		var storage = new StoreMeasurement(rows, cause -> cause == failure, waits::add);
		var sample = MeasurementSamples.reading("room");
		when(rows.store(sample)).thenThrow(failure);
		assertSame(failure, assertThrows(MeasurementStorageException.class, () -> storage.storeMqtt(sample)).getCause());
		verify(rows, times(3)).store(sample);
		assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(500)), waits);
		assertEquals(0, storage.activeCalls());
		doReturn(StoreResult.DUPLICATE).when(rows).store(sample);
		assertEquals(StoreResult.DUPLICATE, storage.storeMqtt(sample), "Failed writes must not poison later replay");
	}

	@Test
	void testRecoveryReturnsOnlyTheSuccessfulAttemptAndDoesNotChangeReceiptTime() {
		var rows = mock(MeasurementRepository.class);
		var sample = MeasurementSamples.reading("room");
		when(rows.store(sample)).thenThrow(new IllegalStateException("transient")).thenReturn(StoreResult.STORED);
		var waits = new ArrayList<Duration>();
		var storage = new StoreMeasurement(rows, failure -> true, waits::add);
		assertEquals(StoreResult.STORED, storage.storeMqtt(sample));
		verify(rows, times(2)).store(sample);
		assertEquals(List.of(Duration.ofMillis(100)), waits);
	}

	@Test
	void testHttpMakesOneAttemptAndMqttDoesNotRetryPermanentErrorsOrConflicts() {
		var rows = mock(MeasurementRepository.class);
		var failure = new IllegalStateException("permanent");
		var waits = new ArrayList<Duration>();
		var storage = new StoreMeasurement(rows, cause -> true, waits::add);
		when(rows.store(any())).thenThrow(failure);
		assertThrows(MeasurementStorageException.class, () -> storage.store(MeasurementSamples.reading("room")));
		assertEquals(List.of(), waits);
		var mqtt = new StoreMeasurement(rows, cause -> false, waits::add);
		assertThrows(MeasurementStorageException.class, () -> mqtt.storeMqtt(MeasurementSamples.reading("room")));
		doReturn(StoreResult.CONFLICT).when(rows).store(any());
		assertEquals(StoreResult.CONFLICT, mqtt.storeMqtt(MeasurementSamples.reading("room")));
		assertEquals(List.of(), waits);
		verify(rows, times(3)).store(any());
	}

	@Test
	void testEightPermitsAreSharedByHttpAndMqttAndAreReleasedAfterCompletion() throws Exception {
		var rows = mock(MeasurementRepository.class);
		var entered = new CountDownLatch(8);
		var finish = new CountDownLatch(1);
		when(rows.store(any())).thenAnswer(invocation -> {
			entered.countDown();
			assertTrue(finish.await(5, TimeUnit.SECONDS));
			return StoreResult.STORED;
		});
		var storage = new StoreMeasurement(rows);
		try (var executor = Executors.newFixedThreadPool(8)) {
			var calls = new ArrayList<java.util.concurrent.Future<StoreResult>>();
			try {
				for (int index = 0; index < 8; index++) {
					boolean mqtt = index % 2 == 0;
					calls.add(executor.submit(() -> mqtt ? storage.storeMqtt(MeasurementSamples.reading("room"))
							: storage.store(MeasurementSamples.reading("room"))));
				}
				assertTrue(entered.await(5, TimeUnit.SECONDS));
				assertEquals(8, storage.activeCalls());
				assertEquals(Reason.CAPACITY, assertThrows(MeasurementStorageException.class,
						() -> storage.store(MeasurementSamples.reading("room"))).getReason());
				assertEquals(Reason.CAPACITY, assertThrows(MeasurementStorageException.class,
						() -> storage.storeMqtt(MeasurementSamples.reading("room"))).getReason());
			} finally {
				finish.countDown();
			}
			for (var call : calls) {
				assertEquals(StoreResult.STORED, call.get(5, TimeUnit.SECONDS));
			}
		}
		assertEquals(0, storage.activeCalls());
		assertEquals(StoreResult.STORED, storage.store(MeasurementSamples.reading("room")));
	}

	@Test
	void testRetryWaitRetainsPermitAndInterruptedWaitReleasesItWithoutAnotherAttempt() {
		var rows = mock(MeasurementRepository.class);
		when(rows.store(any())).thenThrow(new IllegalStateException("transient"));
		var reference = new java.util.concurrent.atomic.AtomicReference<StoreMeasurement>();
		var storage = new StoreMeasurement(rows, failure -> true, delay -> {
			assertEquals(1, reference.get().activeCalls());
			throw new InterruptedException("test interrupt");
		});
		reference.set(storage);
		try {
			assertEquals(Reason.INTERRUPTED, assertThrows(MeasurementStorageException.class,
					() -> storage.storeMqtt(MeasurementSamples.reading("room"))).getReason());
			assertTrue(Thread.currentThread().isInterrupted());
		} finally {
			Thread.interrupted();
		}
		assertEquals(0, storage.activeCalls());
		verify(rows).store(any());
	}

	@Test
	void testShutdownStopsAdmissionAndWaitsForInFlightCommitWithinItsBudget() throws Exception {
		var rows = mock(MeasurementRepository.class);
		var entered = new CountDownLatch(1);
		var finish = new CountDownLatch(1);
		when(rows.store(any())).thenAnswer(invocation -> {
			entered.countDown();
			assertTrue(finish.await(5, TimeUnit.SECONDS));
			return StoreResult.STORED;
		});
		var storage = new StoreMeasurement(rows);
		try (var executor = Executors.newSingleThreadExecutor()) {
			var call = executor.submit(() -> storage.store(MeasurementSamples.reading("room")));
			try {
				assertTrue(entered.await(5, TimeUnit.SECONDS));
				storage.stopAdmission();
				assertEquals(Reason.STOPPING, assertThrows(MeasurementStorageException.class,
						() -> storage.storeMqtt(MeasurementSamples.reading("room"))).getReason());
				assertFalse(storage.awaitDrained(Duration.ofMillis(10)));
				assertFalse(call.isDone());
			} finally {
				finish.countDown();
			}
			assertTrue(storage.awaitDrained(Duration.ofSeconds(5)));
			assertEquals(StoreResult.STORED, call.get(5, TimeUnit.SECONDS));
		}
		assertEquals(0, storage.activeCalls());
	}
}
