package nl.tufa.poc.bme680.measurement.application;

/** Safe validation reason, without the submitted payload or values. */
public class InvalidMeasurementException extends RuntimeException {
	public InvalidMeasurementException(String message) {
		super(message);
	}
}
