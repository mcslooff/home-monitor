package nl.tufa.poc.bme680.weather.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportLease;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow.Kind;
import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherSource;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadClient;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;

@RequiredArgsConstructor
public final class WeatherImporter {
	public enum Outcome { NO_WORK, BUSY, IMPORTED, SKIPPED, FAILED }

	private final WeatherReadClient client;
	private final WeatherRepository repository;
	private final WeatherImportControl control;
	private final Clock clock;
	private final ReentrantLock lock = new ReentrantLock();

	public Outcome runOnce() {
		if (Thread.currentThread().isInterrupted()) {
			return Outcome.NO_WORK;
		}
		if (!lock.tryLock()) {
			return Outcome.BUSY;
		}
		WeatherImportLease lease = null;
		try {
			var claimed = control.claim(clock.instant());
			if (claimed.isEmpty()) {
				return Outcome.NO_WORK;
			}
			lease = claimed.get();
			if (Thread.currentThread().isInterrupted()) {
				throw new InterruptedException();
			}
			requireUnexpired(lease);
			if (lease.window().kind() == Kind.REPAIR && completeLocally(lease.window())) {
				control.complete(lease, clock.instant(), null, true);
				return Outcome.SKIPPED;
			}
			var window = lease.window();
			List<WeatherObservation> rows = client.read(window.from(), window.to());
			if (rows.size() > 145) {
				throw new IllegalArgumentException("Import response exceeds bound");
			}
			Instant good = null;
			for (var row : rows) {
				if (Thread.currentThread().isInterrupted()) {
					throw new InterruptedException();
				}
				requireUnexpired(lease);
				if (!WeatherSource.ROTTERDAM.stationId().equals(row.stationId())
						|| row.measuredAt().isBefore(window.from()) || !row.measuredAt().isBefore(window.to())) {
					throw new IllegalArgumentException("Unexpected import observation");
				}
				repository.store(row);
				if (row.values().values().stream().anyMatch(value -> value.status() == Status.PRESENT)
						&& (good == null || row.measuredAt().isAfter(good))) {
					good = row.measuredAt();
				}
			}
			control.complete(lease, clock.instant(), good, false);
			return Outcome.IMPORTED;
		} catch (Exception ex) {
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			if (lease != null) {
				String reason = ex instanceof WeatherReadFailure failure ? failure.getReason().name()
						: ex instanceof InterruptedException ? "INTERRUPTED" : "STORAGE";
				Instant retryAt = ex instanceof WeatherReadFailure failure ? failure.getRetryAt() : null;
				if (ex instanceof WeatherReadFailure failure && failure.getHttpStatus() != null) {
					reason += "_HTTP_" + failure.getHttpStatus();
				}
				boolean authenticationBlocked = ex instanceof WeatherReadFailure failure
						&& failure.getReason() == WeatherReadFailure.Reason.AUTHENTICATION;
				try {
					control.failed(lease, clock.instant(), reason, retryAt, authenticationBlocked);
				} catch (RuntimeException unavailable) {
					// The committed lease/attempt reservation survives; no request loop or sensor-thread failure.
				}
			}
			return Outcome.FAILED;
		} finally {
			lock.unlock();
		}
	}

	private boolean completeLocally(WeatherImportWindow window) {
		var page = repository.history(window.from(), window.to(), null, 145);
		if (page.nextAfter() != null) {
			return false;
		}
		Instant expected = window.from();
		for (var row : page.observations()) {
			if (!row.observation().measuredAt().equals(expected)
					|| row.observation().values().size() != WeatherParameter.values().length
					|| row.observation().values().values().stream().anyMatch(value ->
							value.status() != Status.PRESENT && value.status() != Status.UNKNOWN_CODE)) {
				return false;
			}
			expected = expected.plusSeconds(600);
		}
		return !expected.isBefore(window.to());
	}

	private void requireUnexpired(WeatherImportLease lease) {
		if (!clock.instant().isBefore(lease.expiresAt())) {
			throw new IllegalStateException("Weather import lease expired");
		}
	}
}
