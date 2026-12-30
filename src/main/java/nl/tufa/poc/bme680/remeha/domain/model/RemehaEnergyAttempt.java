package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Instant;
import java.time.Duration;
import java.util.HashSet;
import java.util.Objects;

import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyValidationFailure.Code;

/** One energy request outcome attached to the same admitted dashboard poll. */
public record RemehaEnergyAttempt(RemehaEnergyRequest request, Instant collectedAt,
		RemehaEnergyResponse response, Reason failure, Instant retryAt) {
	public static final int MAX_PERIODS = 64;

	public RemehaEnergyAttempt {
		Objects.requireNonNull(request);
		Objects.requireNonNull(collectedAt);
		if ((response == null) == (failure == null) || response != null && retryAt != null) {
			throw new RemehaEnergyValidationFailure(Code.OUTCOME, -1, 0);
		}
		if (response != null) {
			if (response.data().size() > MAX_PERIODS) {
				throw new RemehaEnergyValidationFailure(Code.ROW_LIMIT, -1, 0);
			}
			var times = new HashSet<Instant>();
			var lower = request.from().minusSeconds(36 * 3600);
			var upper = request.validationUpperExclusive();
			for (int index = 0; index < response.data().size(); index++) {
				var period = response.data().get(index);
				var time = period.timeStamp().instant();
				// Accept whole terminal calendar periods; preserve the ORIGINAL stamp, never relabel it.
				if (time == null) {
					throw new RemehaEnergyValidationFailure(Code.MISSING_PERIOD_TIME, index, 0);
				}
				if (time.isBefore(lower)) {
					throw new RemehaEnergyValidationFailure(Code.BEFORE_WINDOW, index, Duration.between(time, lower).getSeconds());
				}
				if (!time.isBefore(upper)) {
					throw new RemehaEnergyValidationFailure(Code.AFTER_WINDOW, index, Duration.between(upper, time).getSeconds());
				}
				if (!times.add(time)) {
					throw new RemehaEnergyValidationFailure(Code.DUPLICATE_PERIOD, index, 0);
				}
			}
		}
	}

	@Override
	public String toString() {
		return "RemehaEnergyAttempt[REDACTED]";
	}
}
