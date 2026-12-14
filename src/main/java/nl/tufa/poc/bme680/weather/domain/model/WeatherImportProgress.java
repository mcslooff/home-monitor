package nl.tufa.poc.bme680.weather.domain.model;

import java.time.Instant;

import lombok.Builder;

@Builder(toBuilder = true)
public record WeatherImportProgress(Instant activatedAt, Instant nextLiveAt, Instant repairCursor,
		Instant nextRepairPassAt, Instant lastGoodMeasuredAt, Instant lastSuccessfulImportAt,
		String lastFailure, Instant lastFailureAt, Instant blockedUntil, int consecutiveFailures,
		boolean authenticationBlocked, WeatherImportWindow pending) {
}
