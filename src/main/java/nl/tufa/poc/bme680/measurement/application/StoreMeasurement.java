package nl.tufa.poc.bme680.measurement.application;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Predicate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException.Reason;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;

/** Bounded synchronous storage; a permit covers the entire call, including retry waits. */
@RequiredArgsConstructor
public class StoreMeasurement {
	private static final int CAPACITY = 8;
	private final MeasurementRepository repository;
	private final Predicate<RuntimeException> transientFailure;
	private final RetryWait retryWait;
	private boolean accepting = true;
	private int active;

	public StoreMeasurement(MeasurementRepository repository) {
		this(repository, failure -> false, Thread::sleep);
	}

	public StoreResult store(Measurement measurement) {
		return store(measurement, 1);
	}

	public StoreResult storeMqtt(Measurement measurement) {
		return store(measurement, 3);
	}

	private StoreResult store(Measurement measurement, int attempts) {
		admit();
		try {
			for (int attempt = 1; ; attempt++) {
				if (Thread.currentThread().isInterrupted()) {
					throw new MeasurementStorageException(Reason.INTERRUPTED, null);
				}
				try {
					return Objects.requireNonNull(repository.store(measurement));
				} catch (RuntimeException exception) {
					if (attempt == attempts || !transientFailure.test(exception)) {
						throw new MeasurementStorageException(exception);
					}
					try {
						// Each repository call has already committed or rolled back before waiting.
						retryWait.pause(Duration.ofMillis(attempt == 1 ? 100 : 500));
					} catch (InterruptedException interrupted) {
						Thread.currentThread().interrupt();
						throw new MeasurementStorageException(Reason.INTERRUPTED, interrupted);
					}
				}
			}
		} finally {
			release();
		}
	}

	private synchronized void admit() {
		if (!accepting) {
			throw new MeasurementStorageException(Reason.STOPPING, null);
		}
		if (active == CAPACITY) {
			throw new MeasurementStorageException(Reason.CAPACITY, null);
		}
		active++;
	}

	private synchronized void release() {
		active--;
		notifyAll();
	}

	public synchronized void stopAdmission() {
		accepting = false;
	}

	public synchronized int activeCalls() {
		return active;
	}

	/** Returns false on budget expiry; unfinished calls have no confirmed result yet. */
	public synchronized boolean awaitDrained(Duration budget) throws InterruptedException {
		long remaining = budget.toNanos();
		long start = System.nanoTime();
		while (active != 0 && remaining > 0) {
			java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(this, remaining);
			remaining = budget.toNanos() - (System.nanoTime() - start);
		}
		return active == 0;
	}

	@FunctionalInterface
	public interface RetryWait {
		void pause(Duration delay) throws InterruptedException;
	}
}
