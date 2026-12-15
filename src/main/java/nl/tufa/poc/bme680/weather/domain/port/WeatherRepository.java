package nl.tufa.poc.bme680.weather.domain.port;

import java.time.Instant;
import java.util.Optional;

import nl.tufa.poc.bme680.weather.domain.model.StoredWeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherHistoryPage;
import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;

public interface WeatherRepository {
	enum StoreResult {
		STORED, UNCHANGED, SUPPLEMENTED, CONFLICT, SUPPLEMENTED_WITH_CONFLICT
	}

	/** One independent atomic observation transaction; no network calls or automatic retries. */
	StoreResult store(WeatherObservation observation);

	Optional<StoredWeatherObservation> find(Instant measuredAt);

	/** Latest stored source point, including partial observations; one bounded indexed read. */
	Optional<StoredWeatherObservation> latest();

	/** Half-open, at most 366 days, limit 1..600, one lookahead and keyset cursor. */
	WeatherHistoryPage history(Instant from, Instant to, Instant after, int limit);
}
