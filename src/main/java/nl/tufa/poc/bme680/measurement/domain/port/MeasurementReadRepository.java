package nl.tufa.poc.bme680.measurement.domain.port;

import java.util.Optional;
import java.time.Duration;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryPage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;

/** Each call owns one bounded read-only snapshot, independent of ingestion transactions. */
public interface MeasurementReadRepository {
	int PAGE_SIZE = 100;
	int MAX_WINDOW_SAMPLES = 200_000;
	int MAX_AGGREGATION_SAMPLES = 50_000;

	MeasurementSourcePage sources(String after);

	Optional<Measurement> latest(String deviceId);

	/** Rejects windows above the sample budget, even on subsequent pages. */
	MeasurementHistoryPage history(MeasurementWindow window, MeasurementHistoryCursor cursor);

	/** Raw/aggregated series reject windows above the separate aggregation sample budget. */
	MeasurementSeries series(MeasurementWindow window, Duration gapThreshold);

	MeasurementSeries periods(MeasurementWindow window, MeasurementBucketPeriod period, Duration gapThreshold);
}
