package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;

/** Persistent administrator policy. Calendar boundaries are explicitly UTC, not the browser timezone. */
public record RemehaCollectionSettings(long revision, int dashboardMinutes, int dailyMinutes,
		int monthlyMinutes, int yearlyMinutes, int processingDelayMinutes, int dailyHistoryDays, int monthlyHistoryMonths) {
	public RemehaCollectionSettings {
		if (revision < 0 || dashboardMinutes < 1 || dashboardMinutes > 1440
				|| dailyMinutes < 60 || dailyMinutes > 10080 || monthlyMinutes < 60 || monthlyMinutes > 43200
				|| yearlyMinutes < 60 || yearlyMinutes > 43200 || processingDelayMinutes < 60 || processingDelayMinutes > 2880
				|| dailyHistoryDays < 1 || dailyHistoryDays > 15 || monthlyHistoryMonths < 1 || monthlyHistoryMonths > 18) {
			throw new IllegalArgumentException("Invalid Remeha collection settings");
		}
	}

	public static RemehaCollectionSettings defaults() {
		return new RemehaCollectionSettings(0, 10, 60, 1440, 1440, 60, 15, 18);
	}

	public Duration interval(Granularity granularity) {
		return Duration.ofMinutes(switch (granularity) {
			case DAILY -> dailyMinutes;
			case MONTHLY -> monthlyMinutes;
			case YEARLY -> yearlyMinutes;
		});
	}

	public Instant effectiveNow(Instant now) {
		return now.minusSeconds(processingDelayMinutes * 60L).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
	}

	public Instant bucketStart(Granularity granularity, Instant time) {
		var date = time.atZone(ZoneOffset.UTC).toLocalDate();
		var start = switch (granularity) {
			case DAILY -> date;
			case MONTHLY -> date.withDayOfMonth(1);
			case YEARLY -> date.withDayOfYear(1);
		};
		return start.atStartOfDay(ZoneOffset.UTC).toInstant();
	}

	public Instant nextBucket(Granularity granularity, Instant start) {
		var date = start.atZone(ZoneOffset.UTC).toLocalDate();
		var next = switch (granularity) {
			case DAILY -> date.plusDays(1);
			case MONTHLY -> date.plusMonths(1);
			case YEARLY -> date.plusYears(1);
		};
		return next.atStartOfDay(ZoneOffset.UTC).toInstant();
	}

	/** Fetch at most one calendar bucket per admitted dashboard, so hourly/daily aggregates stay bounded. */
	public Optional<RemehaEnergyRequest> request(String source, String appliance, Granularity granularity,
			Instant finalizedUntil, Instant now) {
		var today = now.atZone(ZoneOffset.UTC).toLocalDate();
		var oldestDate = switch (granularity) {
			case DAILY -> today.minusDays(finalizedUntil == null ? dailyHistoryDays - 1L : Math.max(1, dailyHistoryDays - 1L));
			case MONTHLY -> today.withDayOfMonth(1).minusMonths(finalizedUntil == null
					? monthlyHistoryMonths - 1L : Math.max(1, monthlyHistoryMonths - 1L));
			case YEARLY -> finalizedUntil == null ? effectiveNow(now).atZone(ZoneOffset.UTC).toLocalDate().withDayOfYear(1)
					: today.withDayOfYear(1).minusYears(1);
		};
		var oldest = oldestDate.atStartOfDay(ZoneOffset.UTC).toInstant();
		var current = bucketStart(granularity, effectiveNow(now));
		if (oldest.isAfter(current)) {
			oldest = current;
		}
		var from = finalizedUntil == null || finalizedUntil.isBefore(oldest) ? oldest : finalizedUntil;
		// During the processing delay at a boundary the previous bucket is not yet final.
		if (from.isAfter(current)) {
			return Optional.empty();
		}
		var end = nextBucket(granularity, from).minusSeconds(1);
		var to = end.isBefore(effectiveNow(now)) ? end : effectiveNow(now);
		return from.isBefore(to) ? Optional.of(new RemehaEnergyRequest(source, appliance, granularity, from, to))
				: Optional.empty();
	}

	/** Remember the open bucket; advance past it only after a successful fetch at end+delay, even if explicitly empty. */
	public Instant finalizedUntil(RemehaEnergyAttempt attempt) {
		if (attempt.response() == null) {
			return null;
		}
		var request = attempt.request();
		var end = nextBucket(request.granularity(), bucketStart(request.granularity(), request.from()));
		if (!request.from().equals(bucketStart(request.granularity(), request.from()))
				|| request.to().isBefore(end.minusSeconds(1)) || effectiveNow(attempt.collectedAt()).isBefore(end)) {
			return request.from();
		}
		return end;
	}
}
