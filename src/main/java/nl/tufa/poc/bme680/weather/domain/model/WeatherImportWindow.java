package nl.tufa.poc.bme680.weather.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public record WeatherImportWindow(Kind kind, Instant from, Instant to, boolean completesRepairPass) {
	public enum Kind { LIVE, REPAIR }

	public WeatherImportWindow {
		Objects.requireNonNull(kind);
		Objects.requireNonNull(from);
		Objects.requireNonNull(to);
		if (!from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(1)) > 0) {
			throw new IllegalArgumentException("Invalid bounded import window");
		}
	}
}
