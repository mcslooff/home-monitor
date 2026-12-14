package nl.tufa.poc.bme680.weather.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import nl.tufa.poc.bme680.weather.domain.model.WeatherImportProgress;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow.Kind;

/** Source cadence and polite request budget are separate concepts. No I/O. */
public final class WeatherImportPlanner {
	public static final Duration REQUEST_SPACING = Duration.ofMinutes(3);
	public static final Duration LEASE_DURATION = Duration.ofMinutes(10);
	public static final Duration PUBLICATION_DELAY = Duration.ofSeconds(195);
	public static final Duration REPAIR_INTERVAL = Duration.ofHours(6);

	public WeatherImportProgress initialize(Instant now) {
		Instant activation = now;
		Instant firstSample = ceiling(now);
		return WeatherImportProgress.builder().activatedAt(activation)
				.nextLiveAt(firstSample.plus(PUBLICATION_DELAY))
				.repairCursor(firstSample).nextRepairPassAt(firstSample.plusSeconds(3600)).build();
	}

	public Optional<WeatherImportWindow> plan(WeatherImportProgress progress, Instant now) {
		Instant lower = lower(progress, now);
		if (progress.pending() != null && progress.pending().to().isAfter(lower)) {
			var pending = progress.pending();
			return Optional.of(new WeatherImportWindow(pending.kind(), max(pending.from(), lower),
					pending.to(), pending.completesRepairPass()));
		}
		Instant latest = floor(now.minus(PUBLICATION_DELAY));
		if (!now.isBefore(progress.nextLiveAt()) && !latest.isBefore(ceiling(progress.activatedAt()))) {
			return Optional.of(new WeatherImportWindow(Kind.LIVE,
					max(lower, latest.minusSeconds(3600)), latest.plusSeconds(1), false));
		}
		// Leave room for the next current-data request; never run two parallel clients.
		if (now.isBefore(progress.nextRepairPassAt())
				|| !now.plus(REQUEST_SPACING).plusSeconds(30).isBefore(progress.nextLiveAt())) {
			return Optional.empty();
		}
		Instant upper = latest.minusSeconds(3600);
		Instant cursor = max(progress.repairCursor(), lower);
		if (!cursor.isBefore(upper)) {
			// A pass was caught up previously; restart at the oldest eligible interval.
			cursor = lower;
		}
		if (!cursor.isBefore(upper)) {
			return Optional.empty();
		}
		Instant to = cursor.plus(Duration.ofDays(1));
		if (to.isAfter(upper)) {
			to = upper;
		}
		return Optional.of(new WeatherImportWindow(Kind.REPAIR, cursor, to, to.equals(upper)));
	}

	public WeatherImportProgress complete(WeatherImportProgress progress, WeatherImportWindow window,
			Instant now, Instant goodMeasuredAt, boolean skipped) {
		var updated = progress.toBuilder().pending(null).blockedUntil(null);
		if (window.kind() == Kind.LIVE) {
			updated.nextLiveAt(window.to().minusSeconds(1).plusSeconds(600).plus(PUBLICATION_DELAY));
		} else {
			updated.repairCursor(window.to());
			if (window.completesRepairPass()) {
				updated.nextRepairPassAt(now.plus(REPAIR_INTERVAL)).repairCursor(lower(progress, now));
			}
		}
		if (!skipped) {
			updated.lastSuccessfulImportAt(now).consecutiveFailures(0);
		}
		if (goodMeasuredAt != null) {
			updated.lastGoodMeasuredAt(progress.lastGoodMeasuredAt() == null ? goodMeasuredAt
					: max(progress.lastGoodMeasuredAt(), goodMeasuredAt));
		}
		return updated.build();
	}

	private Instant lower(WeatherImportProgress progress, Instant now) {
		return max(ceiling(progress.activatedAt()), ceiling(now.minus(Duration.ofDays(7))));
	}

	private Instant floor(Instant value) {
		return Instant.ofEpochSecond(Math.floorDiv(value.getEpochSecond(), 600) * 600);
	}

	private Instant ceiling(Instant value) {
		Instant floor = floor(value);
		return floor.equals(value) ? floor : floor.plusSeconds(600);
	}

	private Instant max(Instant a, Instant b) {
		return a.isAfter(b) ? a : b;
	}
}
