package nl.tufa.poc.bme680.heating.domain.model;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Exact raw points or explicitly labelled range buckets. Missing values and internal gaps survive. */
public record TemperatureOverview(List<Bucket> buckets, Duration resolution, int sourcePoints, int usablePoints,
		Instant first, Instant last, Duration supported, int gaps) {
	public static final int DISPLAY_POINTS = 300;
	public TemperatureOverview { buckets = List.copyOf(buckets); }

	public record Bucket(Instant from, Instant to, Instant first, Instant last, BigDecimal minimum, BigDecimal maximum,
			int usable, int missing, boolean gapBefore, boolean gapWithin) { }

	public static TemperatureOverview from(AnalysisWindow window, TemperatureSeries series) {
		boolean raw = series.points().size() <= DISPLAY_POINTS;
		long width = raw ? 0 : (Duration.between(window.from(), window.to()).toNanos()
				+ DISPLAY_POINTS - 1) / DISPLAY_POINTS;
		var builders = new ArrayList<Builder>();
		TemperatureSeries.Point previous = null;
		var supported = Duration.ZERO;
		int gaps = 0;
		int usable = 0;
		int lastIndex = -1;
		Builder current = null;
		for (var point : series.points()) {
			if (point.at().isBefore(window.from()) || point.at().isAfter(window.to())) {
				throw new IllegalArgumentException("Projection contains points outside the selected window");
			}
			boolean connected = previous != null && TemperatureSeries.connects(previous, point);
			if (connected) supported = supported.plus(Duration.between(previous.at(), point.at()));
			else if (previous != null) gaps++;
			int index = raw ? builders.size() : (int) Math.min(DISPLAY_POINTS - 1,
					Duration.between(window.from(), point.at()).toNanos() / width);
			if (index != lastIndex) {
				var start = raw ? point.at() : window.from().plusNanos(index * width);
				var end = raw ? point.at() : start.plusNanos(width);
				if (end.isAfter(window.to())) end = window.to();
				current = new Builder(start, end, !connected);
				builders.add(current);
				lastIndex = index;
			} else if (!connected) current.gapWithin = true;
			current.add(point);
			if (point.celsius() != null) usable++;
			previous = point;
		}
		return new TemperatureOverview(builders.stream().map(Builder::build).toList(), Duration.ofNanos(width),
				series.points().size(), usable, series.points().isEmpty() ? null : series.points().getFirst().at(),
				series.points().isEmpty() ? null : series.points().getLast().at(), supported, gaps);
	}

	private static final class Builder {
		private final Instant from;
		private final Instant to;
		private final boolean gapBefore;
		private Instant first;
		private Instant last;
		private BigDecimal minimum;
		private BigDecimal maximum;
		private int usable;
		private int missing;
		private boolean gapWithin;

		private Builder(Instant from, Instant to, boolean gapBefore) {
			this.from = from;
			this.to = to;
			this.gapBefore = gapBefore;
		}

		private void add(TemperatureSeries.Point point) {
			if (first == null) first = point.at();
			last = point.at();
			if (point.celsius() == null) {
				missing++;
				gapWithin = true;
			} else {
				minimum = minimum == null ? point.celsius() : minimum.min(point.celsius());
				maximum = maximum == null ? point.celsius() : maximum.max(point.celsius());
				usable++;
			}
		}

		private Bucket build() {
			boolean edgeGap = Duration.between(from, first).compareTo(TemperatureSeries.MAX_GAP) > 0
					|| Duration.between(last, to).compareTo(TemperatureSeries.MAX_GAP) > 0;
			return new Bucket(from, to, first, last, minimum, maximum, usable, missing, gapBefore, gapWithin || edgeGap);
		}
	}
}
