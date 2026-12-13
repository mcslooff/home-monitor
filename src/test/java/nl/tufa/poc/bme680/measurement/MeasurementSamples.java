package nl.tufa.poc.bme680.measurement;

import java.math.BigDecimal;
import java.time.Instant;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;

public final class MeasurementSamples {
	private MeasurementSamples() {
	}

	public static Measurement persisted(Measurement raw) {
		return raw.toBuilder().calculated(AirProperties.from(raw).stored()).build();
	}

	static Measurement reading(String device) {
		return Measurement.builder()
				.deviceId(device)
				.stationName("living-room")
				.measuredAt(Instant.parse("2026-11-22T14:40:59Z"))
				.receivedAt(Instant.parse("2026-12-01T17:40:20.934Z"))
				.temperature(new BigDecimal("18.293"))
				.humidity(new BigDecimal("51.787"))
				.airPressure(new BigDecimal("1013.890"))
				.gasResistance(new BigDecimal("1146.9"))
				.batteryVoltage(new BigDecimal("3.836"))
				.build();
	}

	static Measurement withTemperature(Measurement sample, String temperature) {
		return sample.toBuilder().temperature(new BigDecimal(temperature)).build();
	}
}
