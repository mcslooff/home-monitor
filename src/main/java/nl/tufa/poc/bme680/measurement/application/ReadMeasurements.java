package nl.tufa.poc.bme680.measurement.application;

import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.application.MeasurementReadException.Reason;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryPage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;

/** Two concurrent data calls, no queue/retries; a permit precedes repository/connection access. */
@RequiredArgsConstructor
public class ReadMeasurements {
	private final MeasurementReadRepository repository;
	private final Semaphore capacity = new Semaphore(2);

	public MeasurementSourcePage sources(String after) {
		if (after != null) {
			MeasurementWindow.requireDeviceId(after);
		}
		return read(() -> repository.sources(after));
	}

	public Measurement latest(String deviceId) {
		MeasurementWindow.requireDeviceId(deviceId);
		return read(() -> repository.latest(deviceId).orElseThrow(MeasurementSourceNotFoundException::new));
	}

	public MeasurementHistoryPage history(MeasurementWindow window, MeasurementHistoryCursor cursor) {
		Objects.requireNonNull(window, "window");
		if (cursor != null && !window.equals(cursor.window())) {
			throw new IllegalArgumentException("History cursor does not match the selected source/window");
		}
		return read(() -> repository.history(window, cursor));
	}

	private <T> T read(Supplier<T> operation) {
		if (Thread.currentThread().isInterrupted()) {
			throw new MeasurementReadException(Reason.INTERRUPTED, null);
		}
		if (!capacity.tryAcquire()) {
			throw new MeasurementReadException(Reason.CAPACITY, null);
		}
		try {
			var result = Objects.requireNonNull(operation.get());
			if (Thread.currentThread().isInterrupted()) {
				throw new MeasurementReadException(Reason.INTERRUPTED, null);
			}
			return result;
		} catch (MeasurementReadException | MeasurementSourceNotFoundException | MeasurementWindowLimitException exception) {
			throw exception;
		} catch (RuntimeException exception) {
			throw new MeasurementReadException(Reason.STORAGE, exception);
		} finally {
			capacity.release();
		}
	}
}
