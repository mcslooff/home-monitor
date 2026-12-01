package nl.tufa.poc.bme680.measurement.application;

/**
 * A rejected device clock value, not a storage failure. Deliberately separate
 * from IllegalArgumentException, which a repository proxy can translate into a
 * database API-usage exception.
 */
public class InvalidMeasurementTimeException extends RuntimeException {
	public InvalidMeasurementTimeException(String message) {
		super(message);
	}
}
