package nl.tufa.poc.bme680.dashboard.application;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementMetric;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketLimitException;
import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException.Problem;

/** URL policy only: all returned boundaries are concrete UTC instants, never relative cursors. */
public record HistorySelection(MeasurementWindow window, MeasurementMetric metric, MeasurementBucketPeriod period,
		MeasurementHistoryCursor cursor) {
	private static final Set<String> KEYS = Set.of("metric", "range", "from", "to", "period", "cursor");
	private static final Set<MeasurementBucketPeriod> PERIODS = Set.of(MeasurementBucketPeriod.MINUTE,
			MeasurementBucketPeriod.HOUR, MeasurementBucketPeriod.DAY, MeasurementBucketPeriod.WEEK,
			MeasurementBucketPeriod.MONTH, MeasurementBucketPeriod.QUARTER, MeasurementBucketPeriod.YEAR);

	public static HistorySelection parse(String source, Map<String, String> parameters, Instant now, boolean periods) {
		MeasurementWindow.requireDeviceId(source);
		if (!KEYS.containsAll(parameters.keySet()) || !periods && parameters.containsKey("period")
				|| periods && parameters.containsKey("cursor")) {
			throw new IllegalArgumentException("Invalid history parameters");
		}
		MeasurementMetric metric;
		try {
			metric = MeasurementMetric.valueOf(parameters.getOrDefault("metric", "temperature").toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException invalid) {
			throw new HistoryFilterException("metric", Problem.METRIC);
		}
		Instant from;
		Instant to;
		boolean explicit = parameters.containsKey("from") || parameters.containsKey("to");
		if (explicit) {
			if (parameters.containsKey("range")) {
				throw new HistoryFilterException("range", Problem.MIXED_WINDOW);
			}
			from = boundary(parameters.get("from"), "from");
			to = boundary(parameters.get("to"), "to");
		} else {
			if (parameters.containsKey("cursor")) {
				throw new IllegalArgumentException("Paging requires concrete bounds");
			}
			Duration duration = switch (parameters.getOrDefault("range", "24h")) {
				case "1h" -> Duration.ofHours(1);
				case "24h" -> Duration.ofHours(24);
				case "7d" -> Duration.ofDays(7);
				case "30d" -> Duration.ofDays(30);
				default -> throw new HistoryFilterException("range", Problem.RANGE);
			};
			to = now;
			from = to.minus(duration);
		}
		MeasurementWindow window;
		try {
			window = new MeasurementWindow(source, from, to);
		} catch (IllegalArgumentException invalid) {
			if (!from.isBefore(to)) {
				throw new HistoryFilterException("to", Problem.ORDER);
			}
			if (Duration.between(from, to).compareTo(Duration.ofDays(366)) > 0) {
				throw new HistoryFilterException(Map.of("from", Problem.WINDOW_LENGTH, "to", Problem.WINDOW_LENGTH), from, to);
			}
			if (from.isBefore(Instant.ofEpochSecond(1))) {
				throw new HistoryFilterException("from", Problem.STORAGE_RANGE);
			}
			if (to.isAfter(Instant.ofEpochSecond(253402300800L))) {
				throw new HistoryFilterException("to", Problem.STORAGE_RANGE);
			}
			throw invalid;
		}
		MeasurementBucketPeriod period = null;
		if (periods) {
			try {
				period = MeasurementBucketPeriod.valueOf(parameters.getOrDefault("period", "day").toUpperCase(Locale.ROOT));
			} catch (IllegalArgumentException invalid) {
				throw new HistoryFilterException("period", Problem.PERIOD);
			}
			if (!PERIODS.contains(period)) {
				throw new HistoryFilterException("period", Problem.PERIOD);
			}
			try {
				period.spans(window);
			} catch (MeasurementBucketLimitException limit) {
				throw new HistoryFilterException(Map.of("period", Problem.POINT_LIMIT,
						"from", Problem.POINT_LIMIT, "to", Problem.POINT_LIMIT), from, to);
			}
		}
		var selection = new HistorySelection(window, metric, period, null);
		var cursor = parameters.containsKey("cursor") ? selection.decode(parameters.get("cursor")) : null;
		return new HistorySelection(window, metric, period, cursor);
	}

	private static Instant boundary(String value, String field) {
		if (value == null || value.isBlank()) {
			throw new HistoryFilterException(field, Problem.REQUIRED);
		}
		if (value.length() > 64) {
			throw new HistoryFilterException(field, Problem.ISO_OFFSET);
		}
		OffsetDateTime parsed;
		try {
			parsed = OffsetDateTime.parse(value);
		} catch (DateTimeException invalid) {
			throw new HistoryFilterException(field, Problem.ISO_OFFSET);
		}
		if (!parsed.getOffset().equals(java.time.ZoneOffset.UTC)
				&& !MeasurementBucketPeriod.DISPLAY_ZONE.getRules().getValidOffsets(parsed.toLocalDateTime()).contains(parsed.getOffset())) {
			throw new HistoryFilterException(field, Problem.AMSTERDAM_OFFSET);
		}
		return parsed.toInstant();
	}

	private static Instant offsetInstant(String value) {
		if (value == null || value.length() > 64) {
			throw new IllegalArgumentException("Both bounds require ISO timestamps with offsets");
		}
		try {
			var parsed = OffsetDateTime.parse(value);
			// UTC is always accepted. A local Amsterdam wall time must use one of its real offsets.
			if (!parsed.getOffset().equals(java.time.ZoneOffset.UTC)
					&& !MeasurementBucketPeriod.DISPLAY_ZONE.getRules().getValidOffsets(parsed.toLocalDateTime())
							.contains(parsed.getOffset())) {
				throw new IllegalArgumentException("Invalid local time/offset for Europe/Amsterdam");
			}
			return parsed.toInstant();
		} catch (DateTimeException failure) {
			throw new IllegalArgumentException("Invalid timestamp; an explicit offset is required");
		}
	}

	public String encode(MeasurementHistoryCursor next) {
		if (!window.equals(next.window())) {
			throw new IllegalArgumentException("Mismatched cursor");
		}
		return Base64.getUrlEncoder().withoutPadding().encodeToString((prefix() + next.after()).getBytes(StandardCharsets.UTF_8));
	}

	private MeasurementHistoryCursor decode(String value) {
		if (value == null || value.length() > 1024) {
			throw new IllegalArgumentException("Invalid cursor");
		}
		String decoded = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
		if (!decoded.startsWith(prefix())) {
			throw new IllegalArgumentException("Cursor does not match source, range, metric and order");
		}
		return new MeasurementHistoryCursor(window, offsetInstant(decoded.substring(prefix().length())));
	}

	private String prefix() {
		return "v1\n" + window.deviceId() + "\n" + window.from() + "\n" + window.to() + "\n" + metric + "\nascending\n";
	}
}
