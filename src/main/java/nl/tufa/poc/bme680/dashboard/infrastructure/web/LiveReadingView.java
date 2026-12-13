package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements.Reading;

/** Formatting only: values remain BigDecimal until this boundary. */
public record LiveReadingView(String deviceId, String label, String measuredAt, String receivedAt,
		String measuredLabel, String receivedLabel, long ageSeconds, boolean stale, boolean future,
		String temperature, String humidity, String pressure, String gas, String battery) {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss.SSS XXX")
			.withZone(ZoneId.of("Europe/Amsterdam"));

	public static LiveReadingView from(Reading reading) {
		var row = reading.measurement();
		return new LiveReadingView(row.deviceId(), row.stationName(), row.measuredAt().toString(),
				row.receivedAt().toString(), time(row.measuredAt()), time(row.receivedAt()), reading.age().toSeconds(),
				reading.stale(), reading.future(), number(row.temperature(), 2), number(row.humidity(), 2),
				number(row.airPressure(), 2), number(row.gasResistance(), 2), number(row.batteryVoltage(), 3));
	}

	public static String time(Instant instant) {
		return TIME.format(instant);
	}

	private static String number(BigDecimal value, int places) {
		return value.setScale(places, RoundingMode.HALF_EVEN).toPlainString();
	}
}
