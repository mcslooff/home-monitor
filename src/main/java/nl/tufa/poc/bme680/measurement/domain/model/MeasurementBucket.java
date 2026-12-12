package nl.tufa.poc.bme680.measurement.domain.model;

import java.time.Instant;
import java.util.Map;

public record MeasurementBucket(MeasurementBucketSpan span, long count,
		Map<MeasurementMetric, SampleStatistics> statistics, Instant first, Instant last,
		boolean gapWithin, boolean gapBefore) {
	public MeasurementBucket {
		statistics = Map.copyOf(statistics);
	}
}
