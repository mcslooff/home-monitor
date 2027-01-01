package nl.tufa.poc.bme680.heating.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Elapsed UTC time, independent of local calendar days and daylight-saving transitions. */
public record AnalysisWindow(Instant from, Instant to) {
	public static final Duration MAX_DURATION = Duration.ofDays(31);
	public static final int MAX_CHART_POINTS = 600;

	public AnalysisWindow {
		Objects.requireNonNull(from);
		Objects.requireNonNull(to);
		if (!from.isBefore(to) || Duration.between(from, to).compareTo(MAX_DURATION) > 0) {
			throw new IllegalArgumentException("Analysis requires a positive window of at most 31 elapsed days");
		}
	}
}
