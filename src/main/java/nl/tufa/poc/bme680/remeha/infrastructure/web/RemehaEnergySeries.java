package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.math.BigDecimal;
import java.util.function.Function;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Period;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;

/** Display names for provider fields, not independent claims about their physical calculation. */
public enum RemehaEnergySeries {
	HEATING_CONSUMED("Verwarming — verbruikt", Period::heatingEnergyConsumed),
	HOT_WATER_CONSUMED("Warm water — verbruikt", Period::hotWaterEnergyConsumed),
	COOLING_CONSUMED("Koeling — verbruikt", Period::coolingEnergyConsumed),
	HEATING_DELIVERED("Verwarming — geleverd", Period::heatingEnergyDelivered),
	HOT_WATER_DELIVERED("Warm water — geleverd", Period::hotWaterEnergyDelivered),
	COOLING_DELIVERED("Koeling — geleverd", Period::coolingEnergyDelivered);

	private final String label;
	private final Function<Period, RemehaField<BigDecimal>> field;

	RemehaEnergySeries(String label, Function<Period, RemehaField<BigDecimal>> field) {
		this.label = label;
		this.field = field;
	}

	public String label() { return label; }
	public RemehaField<BigDecimal> value(Period period) { return field.apply(period); }
}
