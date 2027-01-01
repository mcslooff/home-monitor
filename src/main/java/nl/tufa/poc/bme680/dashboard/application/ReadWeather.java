package nl.tufa.poc.bme680.dashboard.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.DateTimeException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature;
import nl.tufa.poc.bme680.weather.domain.model.StoredWeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportStatus;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;
import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException.Problem;

/** Storage-only UI reads; importing is deliberately not a dependency. */
@RequiredArgsConstructor
public final class ReadWeather {
	private final WeatherRepository repository;
	private final WeatherImportControl control;
	private final Clock clock;
	private final boolean enabled;

	public record Current(StoredWeatherObservation observation, WeatherImportStatus status, Instant calculatedAt,
			boolean enabled, boolean observationUnavailable, boolean statusUnavailable,
			ApparentTemperature.Value apparentTemperature) {
		public Current(StoredWeatherObservation observation, WeatherImportStatus status, Instant calculatedAt,
				boolean enabled, boolean observationUnavailable, boolean statusUnavailable) {
			this(observation, status, calculatedAt, enabled, observationUnavailable, statusUnavailable,
					ReadApparentTemperature.weather(observation));
		}
	}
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
		WeatherParameter parameter;
		try {
			parameter = metric == null ? WeatherParameter.ta : WeatherParameter.valueOf(metric);
		} catch (IllegalArgumentException invalid) {
			throw new HistoryFilterException("metric", Problem.METRIC);
		}
		Instant end;
		Instant start;
		if (from != null || to != null) {
			if (range != null) {
				throw new HistoryFilterException("range", Problem.MIXED_WINDOW);
			}
			start = boundary(from, "from");
			end = boundary(to, "to");
		} else {
			int hours = switch (range == null ? "24h" : range) {
				case "1h" -> 1;
				case "24h" -> 24;
				case "4d" -> 96;
				default -> throw new HistoryFilterException("range", Problem.RANGE);
			};
			end = clock.instant().truncatedTo(ChronoUnit.SECONDS);
			start = end.minus(Duration.ofHours(hours));
		}
		if (!start.isBefore(end)) {
			throw new HistoryFilterException("to", Problem.ORDER);
		}
		if (Duration.between(start, end).compareTo(Duration.ofDays(4)) > 0) {
			throw new HistoryFilterException(Map.of("from", Problem.WINDOW_LENGTH, "to", Problem.WINDOW_LENGTH), start, end);
		}
		if (start.getNano() != 0 || end.getNano() != 0) {
			throw new HistoryFilterException(start.getNano() != 0 ? "from" : "to", Problem.WHOLE_SECONDS);
		}
		if (start.isBefore(Instant.parse("1000-01-01T00:00:00Z"))) {
			throw new HistoryFilterException("from", Problem.STORAGE_RANGE);
		}
		if (end.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
			throw new HistoryFilterException("to", Problem.STORAGE_RANGE);
		}
		var page = repository.history(start, end, null, 600);
		if (page.nextAfter() != null) {
			throw new HistoryFilterException(Map.of("from", Problem.POINT_LIMIT, "to", Problem.POINT_LIMIT), start, end);
		}
		return new History(parameter, start, end, page.observations());
	}

	private static Instant boundary(String value, String field) {
		if (value == null || value.isBlank()) {
			throw new HistoryFilterException(field, Problem.REQUIRED);
		}
		if (value.length() > 64) {
			throw new HistoryFilterException(field, Problem.ISO_OFFSET);
		}
		try {
			return OffsetDateTime.parse(value).toInstant();
		} catch (DateTimeException invalid) {
			throw new HistoryFilterException(field, Problem.ISO_OFFSET);
		}
	}
}
