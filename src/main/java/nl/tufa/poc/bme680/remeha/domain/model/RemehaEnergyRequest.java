package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;

/** Explicit UTC request instants, NOT a claim about the provider's timezone or inclusive period boundaries. */
public record RemehaEnergyRequest(String sourceId, String applianceId, Granularity granularity, Instant from, Instant to) {
	public RemehaEnergyRequest {
		RemehaSnapshot.requireSourceId(sourceId);
		if (applianceId == null || applianceId.isBlank() || applianceId.length() > 128) {
			throw new IllegalArgumentException("Invalid Remeha appliance identity");
		}
		Objects.requireNonNull(granularity);
		Objects.requireNonNull(from);
		Objects.requireNonNull(to);
		int maximumDays = switch (granularity) {
			case DAILY -> 7;
			case MONTHLY -> 370;
			case YEARLY -> 1100;
		};
		if (!from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(maximumDays)) > 0) {
			throw new IllegalArgumentException("Invalid Remeha energy window");
		}
	}

	/**
	 * Monthly/yearly responses may include the whole calendar period containing the inclusive request end.
	 * Keep daily behavior and the existing 36-hour timezone/rounding allowance; never alter provider timestamps.
	 */
	public Instant validationUpperExclusive() {
		var end = to.atZone(ZoneOffset.UTC);
		var boundary = switch (granularity) {
			case DAILY -> to;
			case MONTHLY -> end.toLocalDate().withDayOfMonth(1).plusMonths(1)
					.atStartOfDay(ZoneOffset.UTC).toInstant();
			case YEARLY -> end.toLocalDate().withDayOfYear(1).plusYears(1)
					.atStartOfDay(ZoneOffset.UTC).toInstant();
		};
		return boundary.plusSeconds(36 * 3600);
	}

	/** Bounded overlapping lookback: three UTC days/months, or two UTC years. No growing backfill cursor. */
	public static RemehaEnergyRequest recent(String source, String appliance, Granularity granularity, Instant now) {
		var date = LocalDate.ofInstant(now, ZoneOffset.UTC);
		var from = switch (granularity) {
			case DAILY -> date.minusDays(2);
			case MONTHLY -> date.withDayOfMonth(1).minusMonths(2);
			case YEARLY -> date.withDayOfYear(1).minusYears(1);
		};
		var to = switch (granularity) {
			case DAILY -> date.plusDays(1);
			case MONTHLY -> date.withDayOfMonth(1).plusMonths(1);
			case YEARLY -> date.withDayOfYear(1).plusYears(1);
		};
		return new RemehaEnergyRequest(source, appliance, granularity,
				from.atStartOfDay(ZoneOffset.UTC).toInstant(), to.atStartOfDay(ZoneOffset.UTC).toInstant());
	}
}
