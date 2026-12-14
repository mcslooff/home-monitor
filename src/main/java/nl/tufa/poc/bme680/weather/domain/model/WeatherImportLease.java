package nl.tufa.poc.bme680.weather.domain.model;

import java.time.Instant;

public record WeatherImportLease(String token, WeatherImportWindow window, Instant expiresAt) {
}
