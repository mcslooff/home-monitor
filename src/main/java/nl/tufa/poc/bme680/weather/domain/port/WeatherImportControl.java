package nl.tufa.poc.bme680.weather.domain.port;

import java.time.Instant;
import java.util.Optional;

import nl.tufa.poc.bme680.weather.domain.model.WeatherImportLease;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportStatus;

public interface WeatherImportControl {
	Optional<WeatherImportLease> claim(Instant now);

	void complete(WeatherImportLease lease, Instant now, Instant goodMeasuredAt, boolean skipped);

	void failed(WeatherImportLease lease, Instant now, String reason, Instant retryAt, boolean authenticationBlocked);

	WeatherImportStatus status();
}
