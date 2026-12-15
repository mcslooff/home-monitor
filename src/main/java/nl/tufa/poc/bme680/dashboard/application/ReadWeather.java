package nl.tufa.poc.bme680.dashboard.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.weather.domain.model.StoredWeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportStatus;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;

/** Storage-only UI reads; importing is deliberately not a dependency. */
@RequiredArgsConstructor
public final class ReadWeather {
	private final WeatherRepository repository;
	private final WeatherImportControl control;
	private final Clock clock;
	private final boolean enabled;

	public record Current(StoredWeatherObservation observation, WeatherImportStatus status, Instant calculatedAt,
			boolean enabled, boolean observationUnavailable, boolean statusUnavailable) { }
	public record History(WeatherParameter parameter, Instant from, Instant to,
			List<StoredWeatherObservation> observations) { }

	public Current current() {
		Instant now = clock.instant();
		StoredWeatherObservation observation = null;
		WeatherImportStatus status = null;
		boolean observationUnavailable = false;
		boolean statusUnavailable = false;
		try {
			observation = repository.latest().orElse(null);
		} catch (WeatherPersistenceFailure ex) {
			observationUnavailable = true;
		}
		try {
			status = control.status();
		} catch (WeatherPersistenceFailure ex) {
			statusUnavailable = true;
		}
		return new Current(observation, status, now, enabled, observationUnavailable, statusUnavailable);
	}

	public History history(String metric, String from, String to, String range) {
		WeatherParameter parameter = metric == null ? WeatherParameter.ta : WeatherParameter.valueOf(metric);
		Instant end;
		Instant start;
		if (from != null || to != null) {
			if (from == null || to == null || range != null || from.length() > 64 || to.length() > 64) {
				throw new IllegalArgumentException("Invalid weather filters");
			}
			start = OffsetDateTime.parse(from).toInstant();
			end = OffsetDateTime.parse(to).toInstant();
		} else {
			int hours = switch (range == null ? "24h" : range) {
				case "1h" -> 1;
				case "24h" -> 24;
				case "4d" -> 96;
				default -> throw new IllegalArgumentException("Invalid weather range");
			};
			end = clock.instant().truncatedTo(ChronoUnit.SECONDS);
			start = end.minus(Duration.ofHours(hours));
		}
		if (!start.isBefore(end) || Duration.between(start, end).compareTo(Duration.ofDays(4)) > 0
				|| start.getNano() != 0 || end.getNano() != 0
				|| start.isBefore(Instant.parse("1000-01-01T00:00:00Z"))
				|| end.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
			throw new IllegalArgumentException("Invalid bounded weather window");
		}
		var page = repository.history(start, end, null, 600);
		if (page.nextAfter() != null) {
			throw new IllegalArgumentException("Shorter weather window required");
		}
		return new History(parameter, start, end, page.observations());
	}
}
