package nl.tufa.poc.bme680.dashboard.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryPage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;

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
		if (periods) {
			return new Page(selection, measurements.periods(selection.window(), selection.period(), gap), null, now);
		}
		var result = measurements.historyView(selection.window(), selection.cursor(), gap);
		return new Page(selection, result.series(), result.history(), now);
	}

	public record Page(HistorySelection selection, MeasurementSeries series, MeasurementHistoryPage history, Instant calculatedAt) { }
}
