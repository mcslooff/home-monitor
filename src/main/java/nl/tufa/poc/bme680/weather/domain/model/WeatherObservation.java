package nl.tufa.poc.bme680.weather.domain.model;

import java.time.Instant;
import java.util.Map;

public record WeatherObservation(String stationId, Instant measuredAt, Instant receivedAt,
		Map<WeatherParameter, WeatherValue> values) {
	public WeatherObservation {
		values = Map.copyOf(values);
	}
}
