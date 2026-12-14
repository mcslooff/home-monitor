package nl.tufa.poc.bme680.weather.domain.model;

import java.time.Instant;

public record WeatherImportStatus(WeatherImportProgress progress, Instant nextAttemptAt, Instant leaseUntil) {
}
