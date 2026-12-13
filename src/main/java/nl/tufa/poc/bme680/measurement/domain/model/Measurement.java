package nl.tufa.poc.bme680.measurement.domain.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;

import lombok.Builder;

/**
 * One normalized, full-profile measurement. Units are C, %, hPa, kOhm and V.
 * Ingress identity binding and wire-unit validation belong to the caller.
 */
@Builder(toBuilder = true)
public record Measurement(String deviceId, String stationName, Instant measuredAt, Instant receivedAt,
		BigDecimal temperature, BigDecimal humidity, BigDecimal airPressure,
		BigDecimal gasResistance, BigDecimal batteryVoltage, AirProperties calculated) {
	private static final BigDecimal MAX_VALUE = new BigDecimal("99999999999999.999999");
	private static final Instant MAX_MEASURED_AT = Instant.ofEpochSecond(253402300799L);
	private static final Instant MAX_RECEIVED_AT = MAX_MEASURED_AT.plusMillis(999);

	/** Raw ingress does not accept client-supplied calculated results. */
	public Measurement(String deviceId, String stationName, Instant measuredAt, Instant receivedAt,
			BigDecimal temperature, BigDecimal humidity, BigDecimal airPressure,
			BigDecimal gasResistance, BigDecimal batteryVoltage) {
		this(deviceId, stationName, measuredAt, receivedAt, temperature, humidity, airPressure,
				gasResistance, batteryVoltage, null);
	}

	public Measurement {
		requireName(deviceId, "deviceId");
		requireName(stationName, "stationName");
		Objects.requireNonNull(measuredAt, "measuredAt");
		Objects.requireNonNull(receivedAt, "receivedAt");
		if (measuredAt.getNano() != 0 || measuredAt.isBefore(Instant.ofEpochSecond(1))
				|| measuredAt.isAfter(MAX_MEASURED_AT)) {
			throw new IllegalArgumentException("measuredAt must be whole UTC seconds in the supported range");
		}
		if (receivedAt.getNano() % 1_000_000 != 0 || receivedAt.isBefore(Instant.EPOCH)
				|| receivedAt.isAfter(MAX_RECEIVED_AT)) {
			throw new IllegalArgumentException("receivedAt must be UTC milliseconds in the supported range");
		}
		temperature = decimal(temperature, new BigDecimal("-273.15"), MAX_VALUE, "temperature");
		humidity = decimal(humidity, BigDecimal.ZERO, new BigDecimal("100"), "humidity");
		airPressure = decimal(airPressure, BigDecimal.ZERO, MAX_VALUE, "airPressure");
		if (airPressure.signum() == 0) {
			throw new IllegalArgumentException("airPressure must be positive");
		}
		gasResistance = decimal(gasResistance, BigDecimal.ZERO, MAX_VALUE, "gasResistance");
		batteryVoltage = decimal(batteryVoltage, BigDecimal.ZERO, new BigDecimal("5"), "batteryVoltage");
	}

	/** Metadata and receipt time do not change the identity or sensor readings. */
	public boolean hasSameReadings(Measurement other) {
		return temperature.equals(other.temperature) && humidity.equals(other.humidity)
				&& airPressure.equals(other.airPressure) && gasResistance.equals(other.gasResistance)
				&& batteryVoltage.equals(other.batteryVoltage);
	}

	private static void requireName(String value, String field) {
		if (value == null || !value.matches("[A-Za-z0-9_-]{1,64}")) {
			throw new IllegalArgumentException(field + " must contain 1–64 letters, digits, underscores or hyphens");
		}
	}

	private static BigDecimal decimal(BigDecimal value, BigDecimal minimum, BigDecimal maximum, String field) {
		Objects.requireNonNull(value, field);
		if (value.compareTo(minimum) < 0 || value.compareTo(maximum) > 0) {
			throw new IllegalArgumentException(field + " is outside the supported range");
		}
		try {
			return value.setScale(6, RoundingMode.UNNECESSARY);
		} catch (ArithmeticException exception) {
			throw new IllegalArgumentException(field + " must be exactly representable with six decimal places", exception);
		}
	}
}
