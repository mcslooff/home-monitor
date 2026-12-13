package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementMetric;

public record HistoryMetric(MeasurementMetric metric, String label, String unit, int decimals) {
	public static final List<HistoryMetric> ALL = List.of(
			new HistoryMetric(MeasurementMetric.TEMPERATURE, "Temperatuur", "°C", 2),
			new HistoryMetric(MeasurementMetric.HUMIDITY, "Relatieve vochtigheid", "%", 2),
			new HistoryMetric(MeasurementMetric.AIR_PRESSURE, "Druk", "hPa", 2),
			new HistoryMetric(MeasurementMetric.GAS_RESISTANCE, "Gasweerstand", "kΩ", 2),
			new HistoryMetric(MeasurementMetric.BATTERY_VOLTAGE, "Batterij", "V", 3));

	public String key() {
		return metric.name().toLowerCase(Locale.ROOT);
	}

	public static HistoryMetric of(MeasurementMetric metric) {
		return ALL.stream().filter(option -> option.metric() == metric).findFirst().orElseThrow();
	}

	public BigDecimal value(Measurement row) {
		return switch (metric) {
			case TEMPERATURE -> row.temperature();
			case HUMIDITY -> row.humidity();
			case AIR_PRESSURE -> row.airPressure();
			case GAS_RESISTANCE -> row.gasResistance();
			case BATTERY_VOLTAGE -> row.batteryVoltage();
		};
	}
}
