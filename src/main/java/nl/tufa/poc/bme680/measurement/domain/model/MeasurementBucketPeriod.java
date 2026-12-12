package nl.tufa.poc.bme680.measurement.domain.model;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum MeasurementBucketPeriod {
	RAW(0, -1), MINUTE(60, 0), FIVE_MINUTES(300, 0), FIFTEEN_MINUTES(900, 0),
	HOUR(3600, 0), SIX_HOURS(21600, 0), DAY(0, 1), WEEK(0, 2),
	MONTH(0, 3), QUARTER(0, 4), YEAR(0, 5);

	public static final ZoneId DISPLAY_ZONE = ZoneId.of("Europe/Amsterdam");
	public static final int MAX_POINTS = 600;
	private final int seconds;
	private final int calendarCode;

	public List<MeasurementBucketSpan> spans(MeasurementWindow window) {
		Objects.requireNonNull(window, "window");
		if (this == RAW) {
			throw new IllegalArgumentException("Raw samples are not a calendar period");
		}
		var result = new ArrayList<MeasurementBucketSpan>();
		var start = floor(window.from());
		while (start.isBefore(window.to())) {
			if (result.size() == MAX_POINTS) {
				throw new MeasurementBucketLimitException();
			}
			var end = next(start);
			result.add(new MeasurementBucketSpan(key(start), start, end,
					start.isBefore(window.from()) ? window.from() : start,
					end.isAfter(window.to()) ? window.to() : end));
			start = end;
		}
		return List.copyOf(result);
	}

	public static MeasurementBucketPeriod automatic(MeasurementWindow window) {
		for (var period : values()) {
			if (period != RAW) {
				try {
					period.spans(window);
					return period;
				} catch (MeasurementBucketLimitException ignored) {
					// Try the next coarser resolution, before any aggregation query.
				}
			}
		}
		throw new MeasurementBucketLimitException();
	}

	private Instant floor(Instant instant) {
		if (seconds > 0) {
			return Instant.ofEpochSecond(Math.floorDiv(instant.getEpochSecond(), seconds) * seconds);
		}
		var date = instant.atZone(DISPLAY_ZONE).toLocalDate();
		date = switch (this) {
			case DAY -> date;
			case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			case MONTH -> date.withDayOfMonth(1);
			case QUARTER -> date.withMonth((date.getMonthValue() - 1) / 3 * 3 + 1).withDayOfMonth(1);
			case YEAR -> date.withDayOfYear(1);
			default -> throw new IllegalStateException("Unsupported calendar period");
		};
		return date.atStartOfDay(DISPLAY_ZONE).toInstant();
	}

	private Instant next(Instant instant) {
		if (seconds > 0) {
			return instant.plusSeconds(seconds);
		}
		ZonedDateTime start = instant.atZone(DISPLAY_ZONE);
		return switch (this) {
			case DAY -> start.plusDays(1).toInstant();
			case WEEK -> start.plusWeeks(1).toInstant();
			case MONTH -> start.plusMonths(1).toInstant();
			case QUARTER -> start.plusMonths(3).toInstant();
			case YEAR -> start.plusYears(1).toInstant();
			default -> throw new IllegalStateException("Unsupported calendar period");
		};
	}

	private long key(Instant instant) {
		if (seconds > 0) {
			return Math.floorDiv(instant.getEpochSecond(), seconds);
		}
		var date = instant.atZone(DISPLAY_ZONE).toLocalDate();
		return switch (this) {
			case DAY -> date.toEpochDay();
			case WEEK -> Math.floorDiv(date.toEpochDay() + 3, 7);
			case MONTH -> date.getYear() * 12L + date.getMonthValue() - 1;
			case QUARTER -> date.getYear() * 4L + (date.getMonthValue() - 1) / 3;
			case YEAR -> date.getYear();
			default -> throw new IllegalStateException("Unsupported calendar period");
		};
	}
}
