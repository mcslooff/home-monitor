package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;

import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;

/** One energy request outcome attached to the same admitted dashboard poll. */
public record RemehaEnergyAttempt(RemehaEnergyRequest request, Instant collectedAt,
		RemehaEnergyResponse response, Reason failure, Instant retryAt) {
	public static final int MAX_PERIODS = 64;

	public RemehaEnergyAttempt {
		Objects.requireNonNull(request);
		Objects.requireNonNull(collectedAt);
		if ((response == null) == (failure == null) || response != null && retryAt != null) {
			throw new IllegalArgumentException("Invalid Remeha energy outcome");
		}
		if (response != null) {
			if (response.data().size() > MAX_PERIODS) {
				throw new IllegalArgumentException("Too many Remeha energy periods");
			}
			var times = new HashSet<Instant>();
			for (var period : response.data()) {
				var time = period.timeStamp().instant();
				// Allow bounded provider timezone/period rounding; preserve the ORIGINAL stamp, never relabel it.
				if (time == null || time.isBefore(request.from().minusSeconds(36 * 3600))
						|| !time.isBefore(request.to().plusSeconds(36 * 3600)) || !times.add(time)) {
					throw new IllegalArgumentException("Invalid Remeha energy period range");
				}
			}
		}
	}

	@Override
	public String toString() {
		return "RemehaEnergyAttempt[REDACTED]";
	}
}
