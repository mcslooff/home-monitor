package nl.tufa.poc.bme680.heating.domain.model;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Fixed-window least-squares fit on actual time coordinates; not a heating-state or heat-loss model. */
public final class NetCooling {
	public static final Duration WINDOW = Duration.ofHours(2);
	public static final Duration MIN_SPAN = Duration.ofMinutes(90);
	public static final int MIN_POINTS = 3;
	private static final MathContext MATH = MathContext.DECIMAL128;
	private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);

	private NetCooling() { }

	public enum Status { AVAILABLE, INSUFFICIENT_POINTS, INSUFFICIENT_SPAN, GAP }

	public record Rate(Instant from, Instant to, Status status, BigDecimal celsiusPerHour,
			int independentPoints, Duration observedSpan) { }

	public static List<Rate> calculate(AnalysisWindow window, TemperatureSeries series) {
		var result = new ArrayList<Rate>();
		for (var start = window.from(); start.isBefore(window.to());) {
			var end = start.plus(WINDOW);
			if (end.isAfter(window.to())) end = window.to();
			result.add(fit(series, start, end));
			start = end;
		}
		if (result.size() > AnalysisWindow.MAX_CHART_POINTS) throw new IllegalArgumentException("Cooling point budget exceeded");
		return List.copyOf(result);
	}

	private static Rate fit(TemperatureSeries series, Instant from, Instant to) {
		int first = series.lowerBound(from);
		int end = series.lowerBound(to);
		// An observation exactly on the boundary can support both neighbouring fits, not extra elapsed time.
		if (end < series.points().size() && series.points().get(end).at().equals(to)) end++;
		var points = series.points().subList(first, end);
		int count = points.size();
		var span = count < 2 ? Duration.ZERO : Duration.between(points.getFirst().at(), points.getLast().at());
		if (count < MIN_POINTS) return unavailable(from, to, Status.INSUFFICIENT_POINTS, count, span);
		for (int i = 0; i < count; i++) {
			if (points.get(i).celsius() == null || (i > 0 && !TemperatureSeries.connects(points.get(i - 1), points.get(i)))) {
				return unavailable(from, to, Status.GAP, count, span);
			}
		}
		if (span.compareTo(MIN_SPAN) < 0) return unavailable(from, to, Status.INSUFFICIENT_SPAN, count, span);
		if (Duration.between(from, points.getFirst().at()).compareTo(TemperatureSeries.MAX_GAP) > 0
				|| Duration.between(points.getLast().at(), to).compareTo(TemperatureSeries.MAX_GAP) > 0) {
			return unavailable(from, to, Status.GAP, count, span);
		}
		var sumX = BigDecimal.ZERO;
		var sumY = BigDecimal.ZERO;
		for (var point : points) {
			sumX = sumX.add(hours(from, point.at()), MATH);
			sumY = sumY.add(point.celsius(), MATH);
		}
		var meanX = sumX.divide(BigDecimal.valueOf(count), MATH);
		var meanY = sumY.divide(BigDecimal.valueOf(count), MATH);
		var numerator = BigDecimal.ZERO;
		var denominator = BigDecimal.ZERO;
		for (var point : points) {
			var x = hours(from, point.at()).subtract(meanX, MATH);
			numerator = numerator.add(x.multiply(point.celsius().subtract(meanY, MATH), MATH), MATH);
			denominator = denominator.add(x.multiply(x, MATH), MATH);
		}
		return new Rate(from, to, Status.AVAILABLE, numerator.divide(denominator, MATH).negate(), count, span);
	}

	private static Rate unavailable(Instant from, Instant to, Status status, int count, Duration span) {
		return new Rate(from, to, status, null, count, span);
	}

	private static BigDecimal hours(Instant from, Instant to) {
		return TemperatureSeries.seconds(Duration.between(from, to)).divide(SECONDS_PER_HOUR, MATH);
	}
}
