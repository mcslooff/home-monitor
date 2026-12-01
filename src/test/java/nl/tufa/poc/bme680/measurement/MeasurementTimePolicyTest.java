package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementTimeException;
import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;

class MeasurementTimePolicyTest {
	private static final Instant EARLIEST = Instant.parse("2020-01-01T00:00:00Z");
	private static final Instant RECEIPT = Instant.parse("2026-12-01T12:00:00Z");

	@Test
	void testEpochZeroEpochPlusUptimeAndUnsupportedValuesAreRejected() {
		var policy = new MeasurementTimePolicy(EARLIEST, Duration.ofMinutes(1));
		for (Long timestamp : new Long[] {null, -1L, 0L, 10L, 86400L,
				EARLIEST.minusSeconds(1).getEpochSecond(), 253402300800L}) {
			assertThrows(InvalidMeasurementTimeException.class, () -> policy.validateEpochSeconds(timestamp, RECEIPT));
		}
	}

	@Test
	void testOneMinuteBoundaryIsInclusiveAndValidOldBacklogIsNotRewritten() {
		var policy = new MeasurementTimePolicy(EARLIEST, Duration.ofMinutes(1));
		assertDoesNotThrow(() -> policy.validate(EARLIEST, RECEIPT));
		assertDoesNotThrow(() -> policy.validate(RECEIPT.plusSeconds(60), RECEIPT));
		assertThrows(InvalidMeasurementTimeException.class,
				() -> policy.validate(RECEIPT.plusSeconds(60).plusMillis(1), RECEIPT));
	}

	@Test
	void testToleranceAndEarliestDateAreConfigurableAndInvalidConfigurationFails() {
		var strict = new MeasurementTimePolicy(EARLIEST, Duration.ZERO);
		assertDoesNotThrow(() -> strict.validate(RECEIPT, RECEIPT));
		assertThrows(InvalidMeasurementTimeException.class, () -> strict.validate(RECEIPT.plusSeconds(1), RECEIPT));
		var tolerant = new MeasurementTimePolicy(Instant.ofEpochSecond(1), Duration.ofMinutes(2));
		assertDoesNotThrow(() -> tolerant.validateEpochSeconds(10L, RECEIPT));
		assertDoesNotThrow(() -> tolerant.validate(RECEIPT.plusSeconds(120), RECEIPT));
		assertThrows(IllegalArgumentException.class, () -> new MeasurementTimePolicy(EARLIEST, Duration.ofSeconds(-1)));
		assertThrows(IllegalArgumentException.class, () -> new MeasurementTimePolicy(Instant.EPOCH, Duration.ofMinutes(1)));
	}
}
