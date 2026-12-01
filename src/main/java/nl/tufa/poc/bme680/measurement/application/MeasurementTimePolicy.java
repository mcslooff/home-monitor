package nl.tufa.poc.bme680.measurement.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Device time is validated against server receipt time, never rewritten. */
public final class MeasurementTimePolicy {
	private static final long MAX_EPOCH_SECOND = 253402300799L;
	private final Instant earliestTimestamp;
	private final Duration futureTolerance;

	public MeasurementTimePolicy(Instant earliestTimestamp, Duration futureTolerance) {
		this.earliestTimestamp = Objects.requireNonNull(earliestTimestamp, "earliestTimestamp");
		this.futureTolerance = Objects.requireNonNull(futureTolerance, "futureTolerance");
		if (earliestTimestamp.getEpochSecond() < 1 || earliestTimestamp.getEpochSecond() > MAX_EPOCH_SECOND
				|| earliestTimestamp.getNano() != 0 || futureTolerance.isNegative()) {
			throw new IllegalArgumentException("Configure a positive whole-second earliest timestamp and nonnegative future tolerance");
		}
	}

	public void validateEpochSeconds(Long epochSeconds, Instant receivedAt) {
		if (epochSeconds == null || epochSeconds < 1 || epochSeconds > MAX_EPOCH_SECOND) {
			throw new InvalidMeasurementTimeException("timestamp must be positive Unix seconds within the supported range");
		}
		validate(Instant.ofEpochSecond(epochSeconds), receivedAt);
	}

	public void validate(Instant measuredAt, Instant receivedAt) {
		Objects.requireNonNull(measuredAt, "measuredAt");
		Objects.requireNonNull(receivedAt, "receivedAt");
		if (measuredAt.isBefore(earliestTimestamp)) {
			throw new InvalidMeasurementTimeException("timestamp precedes the configured earliest valid measurement");
		}
		if (measuredAt.isAfter(receivedAt)
				&& Duration.between(receivedAt, measuredAt).compareTo(futureTolerance) > 0) {
			throw new InvalidMeasurementTimeException("timestamp exceeds the configured future tolerance");
		}
	}
}
