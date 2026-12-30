package nl.tufa.poc.bme680.remeha.domain.port;

import java.time.Instant;
import java.util.List;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergySample;

public interface RemehaEnergyRepository {
	enum Outcome { SUCCESS, EMPTY, AUTHENTICATION, RATE_LIMIT, REMOTE, TRANSPORT, RESPONSE, STORAGE }
	record Schedule(String applianceId, Granularity granularity, Instant nextAttemptAt,
			Instant collectedAt, Instant finalizedUntil, boolean successful) {
		public Schedule(String applianceId, Granularity granularity, Instant nextAttemptAt) {
			this(applianceId, granularity, nextAttemptAt, null, null, false);
		}
	}
	record PollStatus(Outcome outcome, Instant collectedAt, Instant nextAttemptAt, Integer periodCount) { }
	record Stored(long revision, RemehaEnergySample sample) { }

	/** At most 32 currently capable appliances * three granularities, in one bounded query. */
	List<Schedule> schedules(String sourceId, List<String> appliances);
	/** Bounded latest period revisions; no summation, zero filling or cross-granularity aggregation. */
	List<Stored> periods(RemehaEnergyRequest window, int limit);
	java.util.Optional<PollStatus> status(String sourceId, String applianceId, Granularity granularity);
}
