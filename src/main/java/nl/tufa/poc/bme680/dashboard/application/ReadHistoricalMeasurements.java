package nl.tufa.poc.bme680.dashboard.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;
import nl.tufa.poc.bme680.measurement.application.MeasurementAggregationLimitException;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketLimitException;
import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException.Problem;

public class ReadHistoricalMeasurements {
	private final ReadMeasurements measurements;
	private final Clock clock;
	private final Duration gap;

	public ReadHistoricalMeasurements(ReadMeasurements measurements, Clock clock, Duration gap) {
		this.measurements = Objects.requireNonNull(measurements);
		this.clock = Objects.requireNonNull(clock);
		if (gap == null || gap.isZero() || gap.isNegative()) {
			throw new IllegalArgumentException("Gap duration must be positive");
		}
		this.gap = gap;
	}

	public Page load(String source, Map<String, String> parameters, boolean periods) {
		Instant now = clock.instant();
		var selection = HistorySelection.parse(source, parameters, now, periods);
		try {
			if (periods) {
				return new Page(selection, measurements.periods(selection.window(), selection.period(), gap), now);
			}
			return new Page(selection, measurements.series(selection.window(), gap), now);
		} catch (MeasurementAggregationLimitException limit) {
			throw new HistoryFilterException(Map.of("from", Problem.SAMPLE_LIMIT, "to", Problem.SAMPLE_LIMIT),
					selection.window().from(), selection.window().to());
		} catch (MeasurementBucketLimitException limit) {
			throw new HistoryFilterException(Map.of("from", Problem.POINT_LIMIT, "to", Problem.POINT_LIMIT),
					selection.window().from(), selection.window().to());
		}
	}

	public record Page(HistorySelection selection, MeasurementSeries series, Instant calculatedAt) { }
}
