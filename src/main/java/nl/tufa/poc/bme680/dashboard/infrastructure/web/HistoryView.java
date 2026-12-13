package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.web.util.UriComponentsBuilder;

import nl.tufa.poc.bme680.dashboard.application.HistorySelection;
import nl.tufa.poc.bme680.dashboard.application.ReadHistoricalMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;

public record HistoryView(HistorySelection selection, HistoryMetric metric, HistoryChart chart,
		List<Sample> samples, List<Period> periods, String resolution, String calculatedLabel, Links links) {
	public static HistoryView from(ReadHistoricalMeasurements.Page page, String root) {
		var selection = page.selection();
		var metric = HistoryMetric.of(selection.metric());
		var samples = page.history() == null ? List.<Sample>of() : page.history().measurements().stream()
				.map(row -> new Sample(row.measuredAt().toString(), LiveReadingView.time(row.measuredAt()),
						LiveReadingView.time(row.receivedAt()), row.stationName(), HistoryChart.exact(metric.value(row)))).toList();
		var periods = new ArrayList<Period>();
		for (var bucket : selection.period() == null ? List.<nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucket>of()
				: page.series().buckets()) {
			var stats = HistoryMetric.ALL.stream().map(option -> {
				var value = bucket.statistics().get(option.metric());
				return new Statistics(option.label(), option.unit(), HistoryChart.exact(value.minimum()),
						HistoryChart.exact(value.maximum()), HistoryChart.exact(value.average()));
			}).toList();
			periods.add(new Period(periodTitle(selection.period(), bucket.span().start()),
					LiveReadingView.time(bucket.span().from()), LiveReadingView.time(bucket.span().to()),
					bucket.span().partial(), bucket.count(), bucket.gapWithin() || bucket.gapBefore(), stats));
		}
		boolean periodMode = selection.period() != null;
		String action = root + (periodMode ? "/periods" : "/history");
		var window = selection.window();
		var width = Duration.between(window.from(), window.to());
		String nextPage = page.history() == null || page.history().nextCursor() == null ? null
				: url(action, selection, window, selection.encode(page.history().nextCursor()));
		var links = new Links(action, root, url(root + "/history", selection, window, null),
				url(root + "/periods", selection, window, null),
				adjacent(action, selection, width.negated()), adjacent(action, selection, width), nextPage,
				url(action, selection, window, selection.cursor() == null ? null : selection.encode(selection.cursor())));
		return new HistoryView(selection, metric, HistoryChart.from(page.series(), metric), samples,
				List.copyOf(periods), resolution(page.series().resolution()), LiveReadingView.time(page.calculatedAt()), links);
	}

	private static String adjacent(String action, HistorySelection selection, Duration shift) {
		try {
			var window = selection.window();
			return url(action, selection, new MeasurementWindow(window.deviceId(),
					window.from().plus(shift), window.to().plus(shift)), null);
		} catch (IllegalArgumentException | java.time.DateTimeException failure) {
			return null;
		}
	}

	private static String url(String action, HistorySelection selection, MeasurementWindow window, String cursor) {
		var builder = UriComponentsBuilder.fromPath(action).queryParam("metric", HistoryMetric.of(selection.metric()).key())
				.queryParam("from", window.from()).queryParam("to", window.to());
		if (action.endsWith("/periods")) {
			builder.queryParam("period", (selection.period() == null ? MeasurementBucketPeriod.DAY : selection.period())
					.name().toLowerCase(Locale.ROOT));
		}
		if (cursor != null) {
			builder.queryParam("cursor", cursor);
		}
		return builder.build().encode().toUriString();
	}

	private static String periodTitle(MeasurementBucketPeriod period, Instant start) {
		var date = start.atZone(MeasurementBucketPeriod.DISPLAY_ZONE);
		return switch (period) {
			case DAY -> date.toLocalDate().toString();
			case WEEK -> date.get(WeekFields.ISO.weekBasedYear()) + "-W" + String.format(Locale.ROOT, "%02d",
					date.get(WeekFields.ISO.weekOfWeekBasedYear()));
			case MONTH -> java.time.YearMonth.from(date).toString();
			case QUARTER -> date.getYear() + "-Q" + ((date.getMonthValue() - 1) / 3 + 1);
			case YEAR -> Integer.toString(date.getYear());
			default -> LiveReadingView.time(start);
		};
	}

	public static String resolution(MeasurementBucketPeriod period) {
		return switch (period) {
			case RAW -> "Ruwe samples";
			case MINUTE -> "Minuut";
			case FIVE_MINUTES -> "5 minuten";
			case FIFTEEN_MINUTES -> "15 minuten";
			case HOUR -> "Uur";
			case SIX_HOURS -> "6 uur";
			case DAY -> "Dag";
			case WEEK -> "ISO-week (maandag)";
			case MONTH -> "Maand";
			case QUARTER -> "Kwartaal";
			case YEAR -> "Jaar";
		};
	}

	public record Links(String action, String source, String history, String periods, String previous,
			String nextWindow, String nextPage, String canonical) { }
	public record Sample(String instant, String measuredAt, String receivedAt, String label, String value) { }
	public record Statistics(String label, String unit, String minimum, String maximum, String average) { }
	public record Period(String label, String from, String to, boolean partial, long count, boolean gap,
			List<Statistics> statistics) { }
}
