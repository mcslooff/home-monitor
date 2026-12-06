package nl.tufa.poc.bme680.measurement.application;

/** Storage failed or its commit could not be confirmed; replay can resolve ambiguity. */
public class MeasurementStorageException extends RuntimeException {
	public MeasurementStorageException(Throwable cause) {
		super("measurement storage unavailable; replay may be required", cause);
	}
}
