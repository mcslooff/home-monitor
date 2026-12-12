package nl.tufa.poc.bme680.measurement.application;

public class MeasurementWindowLimitException extends RuntimeException {
	public MeasurementWindowLimitException() {
		super("Measurement window exceeds 200000 samples; select a shorter window");
	}
}
