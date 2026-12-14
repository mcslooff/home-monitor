package nl.tufa.poc.bme680.weather.domain.model;

import java.time.Instant;
import java.util.List;

public record WeatherHistoryPage(List<StoredWeatherObservation> observations, Instant nextAfter) {
	public WeatherHistoryPage {
		observations = List.copyOf(observations);
	}
}
