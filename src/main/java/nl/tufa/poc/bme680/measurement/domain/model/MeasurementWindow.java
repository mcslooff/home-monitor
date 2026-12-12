package nl.tufa.poc.bme680.measurement.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Source-bound half-open UTC window; historical admission policy is not reapplied. */
public record MeasurementWindow(String deviceId, Instant from, Instant to) {
	public MeasurementWindow {
		requireDeviceId(deviceId);
		Objects.requireNonNull(from, "from");
		Objects.requireNonNull(to, "to");
		if (!from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(366)) > 0
				|| from.isBefore(Instant.ofEpochSecond(1))
				|| to.isAfter(Instant.ofEpochSecond(253402300800L))) {
			throw new IllegalArgumentException("Invalid measurement window; use at most 366 days within the storage range");
		}
	}

	public static void requireDeviceId(String deviceId) {
		if (deviceId == null || !deviceId.matches("[A-Za-z0-9_-]{1,64}")) {
			throw new IllegalArgumentException("Invalid measurement source");
		}
	}
}
