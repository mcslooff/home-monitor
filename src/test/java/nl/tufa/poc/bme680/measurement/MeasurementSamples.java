package nl.tufa.poc.bme680.measurement;

import java.math.BigDecimal;
import java.time.Instant;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;

final class MeasurementSamples {
	private MeasurementSamples() {
	}

	static Measurement reading(String device) {
		return new Measurement(device, "living-room", Instant.parse("2026-11-22T14:40:59Z"),
				Instant.parse("2026-12-01T17:40:20.934Z"), new BigDecimal("18.293"),
				new BigDecimal("51.787"), new BigDecimal("1013.890"),
				new BigDecimal("1146.9"), new BigDecimal("3.836"));
	}

	static Measurement withTemperature(Measurement sample, String temperature) {
		return new Measurement(sample.deviceId(), sample.stationName(), sample.measuredAt(), sample.receivedAt(),
				new BigDecimal(temperature), sample.humidity(), sample.airPressure(),
				sample.gasResistance(), sample.batteryVoltage());
	}
}
