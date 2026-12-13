package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

public interface MeasurementChartProjection extends MeasurementBucketProjection {
	int getGapWithin();
}
