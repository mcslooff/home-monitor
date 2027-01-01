package nl.tufa.poc.bme680.measurement.application;

import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import java.time.Duration;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.application.MeasurementReadException.Reason;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryPage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketLimitException;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryView;
import nl.tufa.poc.bme680.measurement.domain.model.IaqReference;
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

	public MeasurementSeries series(MeasurementWindow window, Duration gapThreshold) {
		validateGap(gapThreshold);
		Objects.requireNonNull(window, "window");
		return read(() -> repository.series(window, gapThreshold));
	}

	public MeasurementSeries periods(MeasurementWindow window, MeasurementBucketPeriod period, Duration gapThreshold) {
		validateGap(gapThreshold);
		Objects.requireNonNull(period, "period").spans(window);
		return read(() -> repository.periods(window, period, gapThreshold));
	}

	public MeasurementHistoryView historyView(MeasurementWindow window, MeasurementHistoryCursor cursor, Duration gapThreshold) {
		validateGap(gapThreshold);
		Objects.requireNonNull(window, "window");
		if (cursor != null && !window.equals(cursor.window())) {
			throw new IllegalArgumentException("History cursor does not match the selected source/window");
		}
		return read(() -> repository.historyView(window, cursor, gapThreshold));
	}

	public java.util.List<IaqReference.Hour> iaqHours(java.util.List<IaqReference.Window> windows) {
		var batch = java.util.List.copyOf(windows);
		if (batch.size() > MeasurementReadRepository.SOURCE_PAGE_SIZE
				|| batch.stream().map(IaqReference.Window::deviceId).distinct().count() != batch.size()) {
			throw new IllegalArgumentException("IAQ references require at most 25 distinct visible sensors");
		}
		return batch.isEmpty() ? java.util.List.of() : read(() -> repository.iaqHours(batch));
	}

	private static void validateGap(Duration gapThreshold) {
		if (gapThreshold == null || gapThreshold.isZero() || gapThreshold.isNegative()) {
			throw new IllegalArgumentException("Measurement gap threshold must be positive");
		}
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
		} catch (MeasurementReadException | MeasurementSourceNotFoundException | MeasurementWindowLimitException
				| MeasurementAggregationLimitException | MeasurementBucketLimitException exception) {
			throw exception;
		} catch (RuntimeException exception) {
			throw new MeasurementReadException(Reason.STORAGE, exception);
		} finally {
			capacity.release();
		}
	}
}
