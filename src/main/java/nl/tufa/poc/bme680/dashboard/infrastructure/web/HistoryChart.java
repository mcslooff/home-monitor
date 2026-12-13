package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;
import nl.tufa.poc.bme680.measurement.domain.model.SampleStatistics;

/** Finite SVG coordinates only. Extrema and gaps survive presentation/downsampling. */
public record HistoryChart(List<String> lines, List<Point> points, List<Range> ranges,
		String minimum, String maximum, String summary, boolean empty) {
	public static HistoryChart from(MeasurementSeries series, HistoryMetric metric) {
		var values = new ArrayList<Value>();
		SampleStatistics summary = SampleStatistics.empty();
		if (series.resolution() == MeasurementBucketPeriod.RAW) {
			Instant previous = null;
			for (var row : series.samples()) {
				var value = metric.value(row);
				boolean gap = previous != null && Duration.between(previous, row.measuredAt()).compareTo(series.gapThreshold()) > 0;
				values.add(new Value(row.measuredAt(), value, value, value, gap, false));
				summary = summary.combine(new SampleStatistics(1, value, value, value));
				previous = row.measuredAt();
			}
		} else {
			boolean missing = false;
			for (var bucket : series.buckets()) {
				var stats = bucket.statistics().get(metric.metric());
				if (stats.count() == 0) {
					missing = true;
					continue;
				}
				var middle = bucket.span().from().plus(Duration.between(bucket.span().from(), bucket.span().to()).dividedBy(2));
				values.add(new Value(middle, stats.average(), stats.minimum(), stats.maximum(),
						missing || bucket.gapBefore(), bucket.gapWithin()));
				summary = summary.combine(stats);
				missing = false;
			}
		}
		if (values.size() > MeasurementBucketPeriod.MAX_POINTS) {
			throw new IllegalArgumentException("Chart exceeds point budget");
		}
		if (values.isEmpty()) {
			return new HistoryChart(List.of(), List.of(), List.of(), "", "", "Geen metingen in dit tijdvak.", true);
		}
		var lower = summary.minimum();
		var upper = summary.maximum();
		if (lower.compareTo(upper) == 0) {
			lower = lower.subtract(BigDecimal.ONE);
			upper = upper.add(BigDecimal.ONE);
		}
		var lines = new ArrayList<String>();
		var segment = new ArrayList<String>();
		var points = new ArrayList<Point>();
		var ranges = new ArrayList<Range>();
		for (var value : values) {
			if (value.breakBefore() || value.isolated()) {
				flush(lines, segment);
			}
			double x = 130 + 730.0 * Duration.between(series.window().from(), value.time()).toNanos()
					/ Duration.between(series.window().from(), series.window().to()).toNanos();
			String xs = coordinate(x);
			String ys = y(value.average(), lower, upper);
			points.add(new Point(xs, ys));
			if (series.resolution() != MeasurementBucketPeriod.RAW) {
				ranges.add(new Range(xs, y(value.maximum(), lower, upper), y(value.minimum(), lower, upper)));
			}
			segment.add(xs + "," + ys);
			if (value.isolated()) {
				flush(lines, segment);
			}
		}
		flush(lines, segment);
		String text = summary.count() + " metingen; minimum " + exact(summary.minimum()) + ", maximum "
				+ exact(summary.maximum()) + ", rekenkundig samplegemiddelde " + exact(summary.average()) + " " + metric.unit()
				+ ". Iedere meting telt even zwaar. Ontbrekende metingen zijn niet geïnterpoleerd.";
		return new HistoryChart(List.copyOf(lines), List.copyOf(points), List.copyOf(ranges),
				exact(lower), exact(upper), text, false);
	}

	private static void flush(List<String> lines, List<String> segment) {
		if (segment.size() > 1) {
			lines.add(String.join(" ", segment));
		}
		segment.clear();
	}

	private static String y(BigDecimal value, BigDecimal minimum, BigDecimal maximum) {
		var fraction = value.subtract(minimum).divide(maximum.subtract(minimum), MathContext.DECIMAL128);
		return coordinate(260 - fraction.doubleValue() * 230);
	}

	private static String coordinate(double value) {
		if (!Double.isFinite(value)) {
			throw new IllegalArgumentException("Non-finite chart coordinate");
		}
		return String.format(Locale.ROOT, "%.3f", value);
	}

	public static String exact(BigDecimal value) {
		return value == null ? "—" : value.setScale(6, RoundingMode.HALF_EVEN).toPlainString();
	}

	public record Point(String x, String y) { }
	public record Range(String x, String top, String bottom) { }
	private record Value(Instant time, BigDecimal average, BigDecimal minimum, BigDecimal maximum,
			boolean breakBefore, boolean isolated) { }
}
