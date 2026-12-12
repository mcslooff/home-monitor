package nl.tufa.poc.bme680.measurement.domain.port;

import java.util.Optional;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryPage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;

/** Each call owns one bounded read-only snapshot, independent of ingestion transactions. */
public interface MeasurementReadRepository {
	int PAGE_SIZE = 100;
	int MAX_WINDOW_SAMPLES = 200_000;

	MeasurementSourcePage sources(String after);

	Optional<Measurement> latest(String deviceId);

	/** Rejects windows above the sample budget, even on subsequent pages. */
	MeasurementHistoryPage history(MeasurementWindow window, MeasurementHistoryCursor cursor);
}
