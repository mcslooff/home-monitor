package nl.tufa.poc.bme680.remeha.domain.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** Same wire shape for daily/monthly/yearly. Appliance and granularity come from request context. */
public record RemehaEnergyResponse(RemehaField<RemehaTimestamp> startDateTimeUsed,
		RemehaField<RemehaTimestamp> endDateTimeUsed, List<Period> data) {
	public RemehaEnergyResponse {
		Objects.requireNonNull(startDateTimeUsed);
		Objects.requireNonNull(endDateTimeUsed);
		data = List.copyOf(data);
	}

	public enum Granularity { DAILY, MONTHLY, YEARLY }

	public record Period(RemehaTimestamp timeStamp,
			RemehaField<BigDecimal> heatingEnergyConsumed,
			RemehaField<BigDecimal> hotWaterEnergyConsumed,
			RemehaField<BigDecimal> coolingEnergyConsumed,
			RemehaField<BigDecimal> heatingEnergyDelivered,
			RemehaField<BigDecimal> hotWaterEnergyDelivered,
			RemehaField<BigDecimal> coolingEnergyDelivered) {
		public Period {
			Objects.requireNonNull(timeStamp);
			if (timeStamp.sentinel()) {
				throw new IllegalArgumentException("Missing Remeha energy period");
			}
		}
	}
}
