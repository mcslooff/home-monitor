package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;

class MeasurementTest {
	@Test
	void testExactDecimalNormalizationAndReadingComparisonIgnoreMetadata() {
		var sample = MeasurementSamples.reading("living-room");
		var replay = new Measurement(sample.deviceId(), "renamed", sample.measuredAt(),
				sample.receivedAt().plusSeconds(10), new BigDecimal("18.2930000"),
				sample.humidity(), sample.airPressure(), sample.gasResistance(), sample.batteryVoltage());
		assertTrue(sample.hasSameReadings(replay));
		assertEquals(new BigDecimal("18.293000"), sample.temperature());
		assertEquals(new BigDecimal("1146.900000"), sample.gasResistance());
		assertFalse(sample.hasSameReadings(MeasurementSamples.withTemperature(sample, "18.294")));
		assertEquals(new BigDecimal("0.000000"),
				MeasurementSamples.withTemperature(sample, "-0.000").temperature());
	}

	@Test
	void testUnsupportedNumbersAndMissingFieldsAreRejectedWithoutRounding() {
		var sample = MeasurementSamples.reading("living-room");
		for (String value : new String[] {"18.2930001", "100000000000000", "-273.150001"}) {
			assertThrows(IllegalArgumentException.class, () -> MeasurementSamples.withTemperature(sample, value));
		}
		assertEquals(new BigDecimal("99999999999999.999999"),
				MeasurementSamples.withTemperature(sample, "99999999999999.999999").temperature());
		assertThrows(NullPointerException.class, () -> new Measurement(sample.deviceId(), sample.stationName(),
				sample.measuredAt(), sample.receivedAt(), null, sample.humidity(), sample.airPressure(),
				sample.gasResistance(), sample.batteryVoltage()));
		assertThrows(IllegalArgumentException.class, () -> new Measurement(sample.deviceId(), sample.stationName(),
				sample.measuredAt(), sample.receivedAt(), sample.temperature(), new BigDecimal("100.000001"),
				sample.airPressure(), sample.gasResistance(), sample.batteryVoltage()));
		assertThrows(IllegalArgumentException.class, () -> new Measurement(sample.deviceId(), sample.stationName(),
				sample.measuredAt(), sample.receivedAt(), sample.temperature(), sample.humidity(),
				BigDecimal.ZERO, sample.gasResistance(), sample.batteryVoltage()));
		assertThrows(IllegalArgumentException.class, () -> new Measurement(sample.deviceId(), sample.stationName(),
				sample.measuredAt(), sample.receivedAt(), sample.temperature(), sample.humidity(),
				sample.airPressure(), new BigDecimal("-0.1"), sample.batteryVoltage()));
		assertThrows(IllegalArgumentException.class, () -> new Measurement(sample.deviceId(), sample.stationName(),
				sample.measuredAt(), sample.receivedAt(), sample.temperature(), sample.humidity(),
				sample.airPressure(), sample.gasResistance(), new BigDecimal("5.001")));
	}

	@Test
	void testNamesAndTimestampPrecisionAndRangeAreExplicit() {
		for (String device : new String[] {"", "room with space", "r".repeat(65)}) {
			assertThrows(IllegalArgumentException.class, () -> MeasurementSamples.reading(device));
		}
		var sample = MeasurementSamples.reading("living-room");
		for (Instant time : new Instant[] {Instant.EPOCH, Instant.ofEpochSecond(-1),
				sample.measuredAt().plusNanos(1), Instant.ofEpochSecond(253402300800L)}) {
			assertThrows(IllegalArgumentException.class, () -> withTimes(sample, time, sample.receivedAt()));
		}
		assertThrows(IllegalArgumentException.class,
				() -> withTimes(sample, sample.measuredAt(), sample.receivedAt().plusNanos(1)));
		assertThrows(IllegalArgumentException.class,
				() -> withTimes(sample, sample.measuredAt(), Instant.ofEpochSecond(253402300800L)));
		Instant receipt = Instant.parse("2026-12-01T12:00:00Z");
		assertEquals(Instant.ofEpochSecond(1), withTimes(sample, Instant.ofEpochSecond(1), receipt).measuredAt());
	}

	private static Measurement withTimes(Measurement sample, Instant measuredAt, Instant receivedAt) {
		return new Measurement(sample.deviceId(), sample.stationName(), measuredAt, receivedAt,
				sample.temperature(), sample.humidity(), sample.airPressure(), sample.gasResistance(), sample.batteryVoltage());
	}
}
