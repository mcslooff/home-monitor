package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements.Reading;

/** Formatting only: raw values retain stored precision; derived values are model estimates. */
public record LiveReadingView(String deviceId, String label, String measuredAt, String receivedAt,
		String measuredLabel, String receivedLabel, long ageSeconds, boolean stale, boolean future,
		String temperature, String humidity, String pressure, String gas, String battery, List<CalculatedValue> calculated, IaqReadingView iaq,
		ApparentTemperatureView apparentTemperature) {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss.SSS XXX")
			.withZone(ZoneId.of("Europe/Amsterdam"));

	public static LiveReadingView from(Reading reading) {
		var row = reading.measurement();
		var derived = reading.calculated();
		return new LiveReadingView(row.deviceId(), row.stationName(), row.measuredAt().toString(),
				row.receivedAt().toString(), time(row.measuredAt()), time(row.receivedAt()), reading.age().toSeconds(),
				reading.stale(), reading.future(), number(row.temperature(), 2), number(row.humidity(), 2),
				number(row.airPressure(), 2), number(row.gasResistance(), 2), number(row.batteryVoltage(), 3),
				List.of(calculated("Natteboltemperatuur", "°C", derived.wetBulb()),
						calculated("Dauwpunt / rijppunt", "°C", derived.dewPoint()),
						calculated("Enthalpie", "kJ/kg droge lucht", derived.enthalpy()),
						calculated("Absolute luchtvochtigheid", "g/m³", derived.absoluteHumidity()),
						calculated("Dampdrukdeficit", "kPa", derived.vaporPressureDeficit()),
						calculated("Humidex", "index", derived.humidex()),
						calculated("WBGT-schaduwschatting", "°C", derived.wbgtShade()),
						calculated("Verzadigingsgraad", "%", derived.saturationDegree()),
						calculated("Gecompenseerde gasweerstand", "kΩ", derived.compensatedGasResistance())).stream()
						.map(value -> derived.version() == null
								? new CalculatedValue(value.label(), value.unit(), "Nog niet berekend") : value).toList(),
				IaqReadingView.from(reading.iaq(), row.measuredAt()),
				reading.apparentTemperature() == null ? null : ApparentTemperatureView.from(reading.apparentTemperature()));
	}

	private static CalculatedValue calculated(String label, String unit, BigDecimal value) {
		return new CalculatedValue(label, unit, value == null ? "Niet berekenbaar" : number(value, 2));
	}

	public record CalculatedValue(String label, String unit, String value) { }

	public static String time(Instant instant) {
		return TIME.format(instant);
	}

	private static String number(BigDecimal value, int places) {
		return value.setScale(places, RoundingMode.HALF_EVEN).toPlainString();
	}
}
