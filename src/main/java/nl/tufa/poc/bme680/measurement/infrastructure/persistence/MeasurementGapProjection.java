package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

public interface MeasurementGapProjection {
	long getBucketKey();
	int getGapWithin();
}
