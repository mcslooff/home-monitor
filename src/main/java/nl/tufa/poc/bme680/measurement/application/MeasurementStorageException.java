package nl.tufa.poc.bme680.measurement.application;

import lombok.Getter;

/** Storage failed or its commit could not be confirmed; replay can resolve ambiguity. */
@Getter
public class MeasurementStorageException extends RuntimeException {
	private final Reason reason;

	public MeasurementStorageException(Throwable cause) {
		this(Reason.STORAGE, cause);
	}

	public MeasurementStorageException(Reason reason, Throwable cause) {
		super("measurement storage unavailable; replay may be required", cause);
		this.reason = reason;
	}

	public enum Reason {
		STORAGE, CAPACITY, STOPPING, INTERRUPTED
	}
}
