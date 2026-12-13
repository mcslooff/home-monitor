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

/** URL policy only: all returned boundaries are concrete UTC instants, never relative cursors. */
public record HistorySelection(MeasurementWindow window, MeasurementMetric metric, MeasurementBucketPeriod period,
		MeasurementHistoryCursor cursor) {
	private static final Set<String> KEYS = Set.of("metric", "range", "from", "to", "period", "cursor");
	private static final Set<MeasurementBucketPeriod> PERIODS = Set.of(MeasurementBucketPeriod.MINUTE,
			MeasurementBucketPeriod.HOUR, MeasurementBucketPeriod.DAY, MeasurementBucketPeriod.WEEK,
			MeasurementBucketPeriod.MONTH, MeasurementBucketPeriod.QUARTER, MeasurementBucketPeriod.YEAR);

	public static HistorySelection parse(String source, Map<String, String> parameters, Instant now, boolean periods) {
		if (!KEYS.containsAll(parameters.keySet()) || !periods && parameters.containsKey("period")
				|| periods && parameters.containsKey("cursor")) {
			throw new IllegalArgumentException("Invalid history parameters");
		}
		var metric = MeasurementMetric.valueOf(parameters.getOrDefault("metric", "temperature").toUpperCase(Locale.ROOT));
		Instant from;
		Instant to;
		boolean explicit = parameters.containsKey("from") || parameters.containsKey("to");
		if (explicit) {
			if (parameters.containsKey("range")) {
				throw new IllegalArgumentException("Choose preset or explicit range, not both");
			}
			from = offsetInstant(parameters.get("from"));
			to = offsetInstant(parameters.get("to"));
		} else {
			if (parameters.containsKey("cursor")) {
				throw new IllegalArgumentException("Paging requires concrete bounds");
			}
			Duration duration = switch (parameters.getOrDefault("range", "24h")) {
				case "1h" -> Duration.ofHours(1);
				case "24h" -> Duration.ofHours(24);
				case "7d" -> Duration.ofDays(7);
				case "30d" -> Duration.ofDays(30);
				default -> throw new IllegalArgumentException("Invalid preset");
			};
			to = now;
			from = to.minus(duration);
		}
		var window = new MeasurementWindow(source, from, to);
		MeasurementBucketPeriod period = null;
		if (periods) {
			period = MeasurementBucketPeriod.valueOf(parameters.getOrDefault("period", "day").toUpperCase(Locale.ROOT));
			if (!PERIODS.contains(period)) {
				throw new IllegalArgumentException("Invalid calendar period");
			}
			period.spans(window);
		}
		var selection = new HistorySelection(window, metric, period, null);
		var cursor = parameters.containsKey("cursor") ? selection.decode(parameters.get("cursor")) : null;
		return new HistorySelection(window, metric, period, cursor);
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
