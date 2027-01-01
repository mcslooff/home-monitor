package nl.tufa.poc.bme680.measurement.domain.model;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Sensor-local historical resistance reference, not a clean-air calibration. */
public record IaqReference(Window window, int filledHours, Instant firstHour, Instant lastHour,
		BigDecimal selectedSum, long selectedCount, Instant loadedAt) {
	public static final int HOURS = 168;
	public static final int MINIMUM_HOURS = 72;

	public IaqReference {
		Objects.requireNonNull(window);
		Objects.requireNonNull(loadedAt);
		if (filledHours < 0 || filledHours > HOURS || selectedCount < 0
				|| (selectedSum == null) != (selectedCount == 0)
				|| selectedSum != null && selectedSum.signum() <= 0) {
			throw new IllegalArgumentException("Invalid IAQ reference");
		}
	}

	/** Nearest rank P90: sorted hourly means, one vote per filled hour, rank ceil(0.9*n). */
	public static IaqReference from(Window window, List<Hour> hours, Instant loadedAt) {
		if (hours.size() > HOURS) throw new IllegalArgumentException("Too many IAQ reference hours");
		var unique = new HashSet<Instant>();
		for (var hour : hours) {
			if (!window.deviceId().equals(hour.deviceId()) || hour.start().isBefore(window.from())
					|| !hour.start().isBefore(window.end()) || !unique.add(hour.start())) {
				throw new IllegalArgumentException("IAQ reference contains foreign or duplicate hours");
			}
		}
		Instant first = hours.stream().map(Hour::start).min(Comparator.naturalOrder()).orElse(null);
		Instant last = hours.stream().map(Hour::start).max(Comparator.naturalOrder()).orElse(null);
		boolean covered = hours.size() >= MINIMUM_HOURS
				&& Duration.between(first, last.plus(1, ChronoUnit.HOURS)).compareTo(Duration.ofHours(MINIMUM_HOURS)) >= 0;
		if (!covered) return new IaqReference(window, hours.size(), first, last, null, 0, loadedAt);
		// Compare rational means exactly; neither SQL AVG nor an intermediate decimal rounding decides the rank.
		var sorted = hours.stream().sorted((left, right) -> left.sum().multiply(BigDecimal.valueOf(right.count()))
				.compareTo(right.sum().multiply(BigDecimal.valueOf(left.count())))).toList();
		var selected = sorted.get((9 * sorted.size() + 9) / 10 - 1);
		return new IaqReference(window, hours.size(), first, last, selected.sum(), selected.count(), loadedAt);
	}

	public boolean available() { return selectedSum != null; }

	/** Decimal approximation for explanation only; index arithmetic retains the exact sum/count. */
	public BigDecimal baseline() {
		return available() ? selectedSum.divide(BigDecimal.valueOf(selectedCount), MathContext.DECIMAL128) : null;
	}

	public record Window(String deviceId, Instant end, int compensationVersion, int modelVersion) {
		public Window {
			MeasurementWindow.requireDeviceId(deviceId);
			Objects.requireNonNull(end);
			if (!end.equals(end.truncatedTo(ChronoUnit.HOURS)) || compensationVersion != 1 || modelVersion != 1) {
				throw new IllegalArgumentException("Unsupported IAQ reference window/version");
			}
		}
		public Instant from() { return end.minus(HOURS, ChronoUnit.HOURS); }
	}

	public record Hour(String deviceId, Instant start, BigDecimal sum, long count) {
		public Hour {
			MeasurementWindow.requireDeviceId(deviceId);
			Objects.requireNonNull(start);
			Objects.requireNonNull(sum);
			if (!start.equals(start.truncatedTo(ChronoUnit.HOURS)) || sum.signum() <= 0 || count < 1 || count > 3600) {
				throw new IllegalArgumentException("Invalid IAQ hourly resistance aggregate");
			}
		}
	}
}
