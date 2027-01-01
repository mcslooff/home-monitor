package nl.tufa.poc.bme680.heating.domain.model;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** One exact source/credential-generation/device/zone selection, never an average of sources. */
public record TemperatureSeries(String sourceKey, List<Point> points) {
	public static final int MAX_POINTS = 100_000;
	public static final Duration MAX_GAP = Duration.ofMinutes(20);
	private static final MathContext MATH = MathContext.DECIMAL128;

	public TemperatureSeries {
		if (sourceKey == null || sourceKey.isBlank()) throw new IllegalArgumentException("Temperature source is required");
		if (points.size() > MAX_POINTS) throw new IllegalArgumentException("Temperature row budget exceeded");
		points = List.copyOf(points);
		Instant previous = null;
		for (var point : points) {
			if (previous != null && !previous.isBefore(point.at())) {
				throw new IllegalArgumentException("Temperature times must be unique and increasing");
			}
			previous = point.at();
		}
	}

	/** Null is an explicit absent/unusable point and must break interpolation and fitting. */
	public record Point(Instant at, BigDecimal celsius) {
		public Point {
			Objects.requireNonNull(at);
			if (celsius != null && (celsius.precision() > 100 || Math.abs((long) celsius.scale()) > 1000)) {
				throw new IllegalArgumentException("Temperature decimal exceeds source contract");
			}
		}
	}

	/** Linear interpolation only between adjacent valid points; no hold, extrapolation or gap filling. */
	public BigDecimal at(Instant time) {
		int position = lowerBound(time);
		if (position < points.size() && points.get(position).at().equals(time)) return points.get(position).celsius();
		if (position == 0 || position == points.size()) return null;
		var before = points.get(position - 1);
		var after = points.get(position);
		if (!connects(before, after)) return null;
		var fraction = seconds(Duration.between(before.at(), time))
				.divide(seconds(Duration.between(before.at(), after.at())), MATH);
		return before.celsius().add(after.celsius().subtract(before.celsius()).multiply(fraction, MATH), MATH);
	}

	public int lowerBound(Instant time) {
		int low = 0;
		int high = points.size();
		while (low < high) {
			int middle = (low + high) >>> 1;
			if (points.get(middle).at().isBefore(time)) low = middle + 1;
			else high = middle;
		}
		return low;
	}

	/** Full interval support, including interior gaps even when both endpoint values exist. */
	public boolean covers(Instant from, Instant to) {
		if (!from.isBefore(to) || at(from) == null || at(to) == null) return false;
		int position = lowerBound(from);
		if (position == points.size() || !points.get(position).at().equals(from)) position--;
		while (position + 1 < points.size() && points.get(position).at().isBefore(to)) {
			if (!connects(points.get(position), points.get(position + 1))) return false;
			position++;
		}
		return points.get(position).at().compareTo(to) >= 0;
	}

	public static boolean connects(Point before, Point after) {
		return before.celsius() != null && after.celsius() != null && before.at().isBefore(after.at())
				&& Duration.between(before.at(), after.at()).compareTo(MAX_GAP) <= 0;
	}

	static BigDecimal seconds(Duration duration) {
		return BigDecimal.valueOf(duration.getSeconds()).add(BigDecimal.valueOf(duration.getNano(), 9));
	}
}
