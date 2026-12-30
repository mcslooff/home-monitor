package nl.tufa.poc.bme680.remeha.domain.model;

import java.math.BigDecimal;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.Appliance;

/** Only explicit numerical fields are plottable; never average codes, modes, flags or demand strings. */
public enum RemehaReadingMetric {
	WATER_PRESSURE("Waterdruk", "bar", Scope.APPLIANCE),
	OUTDOOR_APPLIANCE("Buitentemperatuur apparaat", "°C", Scope.APPLIANCE),
	OUTDOOR_INTERNET("Buitentemperatuur internet", "°C", Scope.APPLIANCE),
	OUTDOOR_CLOUD("Buitentemperatuur cloud", "°C", Scope.APPLIANCE),
	ROOM_TEMPERATURE("Kamertemperatuur", "°C", Scope.CLIMATE),
	SET_POINT("Ingestelde temperatuur", "°C", Scope.CLIMATE),
	NEXT_SET_POINT("Volgende ingestelde temperatuur", "°C", Scope.CLIMATE),
	DHW_TEMPERATURE("Warmwatertemperatuur", "°C", Scope.HOT_WATER),
	TARGET_SETPOINT("Doeltemperatuur warm water", "°C", Scope.HOT_WATER);

	public enum Scope { APPLIANCE, CLIMATE, HOT_WATER }
	private final String label;
	private final String unit;
	private final Scope scope;

	RemehaReadingMetric(String label, String unit, Scope scope) {
		this.label = label;
		this.unit = unit;
		this.scope = scope;
	}

	public String label() { return label; }
	public String unit() { return unit; }
	public Scope scope() { return scope; }

	public RemehaField<BigDecimal> value(Appliance appliance, String zone) {
		if (appliance == null) {
			return RemehaField.missing();
		}
		return switch (this) {
			case WATER_PRESSURE -> appliance.waterPressure();
			case OUTDOOR_APPLIANCE, OUTDOOR_INTERNET, OUTDOOR_CLOUD -> {
				var field = appliance.outdoorTemperatureInformation();
				if (field.presence() != RemehaField.Presence.PRESENT) {
					yield field.presence() == RemehaField.Presence.NULL ? RemehaField.nullValue() : RemehaField.missing();
				}
				yield switch (this) {
					case OUTDOOR_APPLIANCE -> field.value().applianceOutdoorTemperature();
					case OUTDOOR_INTERNET -> field.value().internetOutdoorTemperature();
					default -> field.value().cloudOutdoorTemperature();
				};
			}
			case ROOM_TEMPERATURE, SET_POINT, NEXT_SET_POINT -> {
				var zones = appliance.climateZones();
				yield zones.value() == null ? RemehaField.missing() : zones.value().stream()
						.filter(z -> z.climateZoneId().equals(zone)).findFirst().map(z -> switch (this) {
							case ROOM_TEMPERATURE -> z.roomTemperature();
							case SET_POINT -> z.setPoint();
							default -> z.nextSetpoint();
						}).orElseGet(RemehaField::missing);
			}
			case DHW_TEMPERATURE, TARGET_SETPOINT -> {
				var zones = appliance.hotWaterZones();
				yield zones.value() == null ? RemehaField.missing() : zones.value().stream()
						.filter(z -> z.hotWaterZoneId().equals(zone)).findFirst()
						.map(z -> this == DHW_TEMPERATURE ? z.dhwTemperature() : z.targetSetpoint()).orElseGet(RemehaField::missing);
			}
		};
	}
}
