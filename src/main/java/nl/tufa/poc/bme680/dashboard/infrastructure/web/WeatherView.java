package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import nl.tufa.poc.bme680.dashboard.application.ReadWeather.Current;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;

public record WeatherView(boolean available, String measuredAt, String receivedAt, String supplementedAt,
		long ageSeconds, String freshness, String importState, String failure, String successfulAt,
		String goodMeasuredAt, List<Cell> cells, ApparentTemperatureView apparentTemperature, String sourceMeasuredAt) {
	public record Cell(WeatherField field, String value, String receivedAt) { }

	public static WeatherView from(Current current) {
		var stored = current.observation();
		var progress = current.status() == null ? null : current.status().progress();
		String state = current.statusUnavailable() ? "Importstatus tijdelijk niet beschikbaar"
				: !current.enabled() ? "Import uitgeschakeld"
				: progress == null || progress.activatedAt() == null ? "Import nog niet gestart"
				: progress.authenticationBlocked() ? "Import gestopt — authenticatiefout"
				: progress.blockedUntil() != null && current.calculatedAt().isBefore(progress.blockedUntil())
						? "Import gepauzeerd tot " + time(progress.blockedUntil()) : "Import ingeschakeld";
		boolean activeFailure = progress != null && progress.lastFailureAt() != null
				&& (progress.lastSuccessfulImportAt() == null || !progress.lastFailureAt().isBefore(progress.lastSuccessfulImportAt()));
		String failure = activeFailure ? "Importfout: " + reason(progress.lastFailure()) + " — " + time(progress.lastFailureAt()) : null;
		long age = stored == null ? 0 : Math.max(0, Duration.between(stored.observation().measuredAt(), current.calculatedAt()).getSeconds());
		String freshness = current.observationUnavailable() ? "Weergegevens tijdelijk niet beschikbaar"
				: stored == null ? "Nog geen opgeslagen KNMI-waarneming"
				: stored.observation().measuredAt().isAfter(current.calculatedAt()) ? "Klokafwijking: meettijd ligt in de toekomst"
				: Duration.between(stored.observation().measuredAt(), current.calculatedAt()).compareTo(Duration.ofMinutes(30)) > 0
						? "Verouderde waarneming" : "Recente waarneming";
		List<Cell> cells = stored == null ? List.of() : Arrays.stream(WeatherParameter.values()).map(parameter -> {
			var field = WeatherField.of(parameter);
			return new Cell(field, field.display(stored.observation().values().get(parameter)),
					time(stored.fieldReceivedAt().get(parameter)));
		}).toList();
		return new WeatherView(stored != null, stored == null ? null : time(stored.observation().measuredAt()),
				stored == null ? null : time(stored.observation().receivedAt()),
				stored == null ? null : time(stored.lastSupplementedAt()), age, freshness, state, failure,
				progress == null ? null : time(progress.lastSuccessfulImportAt()),
				progress == null ? null : time(progress.lastGoodMeasuredAt()), cells,
				ApparentTemperatureView.from(current.apparentTemperature()),
				stored == null ? null : stored.observation().measuredAt().toString());
	}

	private static String reason(String reason) {
		if (reason == null) {
			return "onbekende fout";
		}
		boolean withStatus = reason.matches("(REMOTE|AUTHENTICATION|RESPONSE)_HTTP_[1-5][0-9]{2}");
		String category = withStatus ? reason.substring(0, reason.indexOf("_HTTP_")) : reason;
		String label = switch (category) {
			case "AUTHENTICATION" -> "authenticatie geweigerd";
			case "UNCONFIGURED", "DISABLED" -> "configuratie niet beschikbaar";
			case "REMOTE" -> "bronaanvraag niet geslaagd";
			case "TRANSPORT" -> "transportfout";
			case "RESPONSE", "WINDOW" -> "onbruikbare bronresponse";
			case "PAUSED", "BUSY" -> "aanvraag uitgesteld";
			case "INTERRUPTED" -> "import onderbroken";
			default -> "opslag of verwerking niet geslaagd";
		};
		return label + (withStatus ? " (HTTP " + reason.substring(reason.length() - 3) + ")" : "");
	}

	public static String time(Instant instant) {
		return instant == null ? null : LiveReadingView.time(instant);
	}
}
