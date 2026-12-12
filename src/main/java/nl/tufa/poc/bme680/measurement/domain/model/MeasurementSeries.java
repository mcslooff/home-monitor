package nl.tufa.poc.bme680.measurement.domain.model;

import java.time.Duration;
import java.util.List;

/** RAW has at most 600 complete samples; otherwise buckets preserve extrema and sample counts. */
public record MeasurementSeries(MeasurementWindow window, MeasurementBucketPeriod resolution,
		Duration gapThreshold, List<Measurement> samples, List<MeasurementBucket> buckets) {
	public MeasurementSeries {
		samples = List.copyOf(samples);
		buckets = List.copyOf(buckets);
	}
}
