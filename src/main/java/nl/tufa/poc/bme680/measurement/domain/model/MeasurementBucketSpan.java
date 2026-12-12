package nl.tufa.poc.bme680.measurement.domain.model;

import java.time.Instant;

/** Natural boundaries for labels, clipped boundaries for the half-open data selection. */
public record MeasurementBucketSpan(long key, Instant start, Instant end, Instant from, Instant to) {
	public boolean partial() {
		return !start.equals(from) || !end.equals(to);
	}
}
