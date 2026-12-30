package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Instant;
import java.util.Objects;

/** Latest received revision of a provider period; upstream labels kWh, provider units/calendar semantics unverified. */
public record RemehaEnergySample(RemehaEnergyRequest request, Instant collectedAt,
		RemehaField<RemehaTimestamp> startDateTimeUsed, RemehaField<RemehaTimestamp> endDateTimeUsed,
		RemehaEnergyResponse.Period period) {
	public RemehaEnergySample {
		Objects.requireNonNull(request);
		Objects.requireNonNull(collectedAt);
		Objects.requireNonNull(startDateTimeUsed);
		Objects.requireNonNull(endDateTimeUsed);
		Objects.requireNonNull(period);
	}
}
