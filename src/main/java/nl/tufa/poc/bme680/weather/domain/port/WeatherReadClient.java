package nl.tufa.poc.bme680.weather.domain.port;

import java.time.Instant;
import java.util.List;

import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;

public interface WeatherReadClient {
	/** Bounded, half-open window; no polling, persistence or automatic retries. */
	List<WeatherObservation> read(Instant from, Instant to);
}
