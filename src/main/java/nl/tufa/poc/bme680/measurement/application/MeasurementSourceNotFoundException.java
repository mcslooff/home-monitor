package nl.tufa.poc.bme680.measurement.application;

public class MeasurementSourceNotFoundException extends RuntimeException {
	public MeasurementSourceNotFoundException() {
		super("Measurement source not found");
	}
}
