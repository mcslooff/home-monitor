package nl.tufa.poc.bme680.measurement.domain.model;

public class MeasurementBucketLimitException extends RuntimeException {
	public MeasurementBucketLimitException() {
		super("Measurement selection exceeds 600 buckets; select a shorter window");
	}
}
