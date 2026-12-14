package nl.tufa.poc.bme680.weather.domain.model;

import java.time.Instant;
import java.util.Map;

public record StoredWeatherObservation(WeatherSource source, WeatherObservation observation,
		Instant lastSupplementedAt, Map<WeatherParameter, Instant> fieldReceivedAt) {
	public StoredWeatherObservation {
		fieldReceivedAt = Map.copyOf(fieldReceivedAt);
	}
}
