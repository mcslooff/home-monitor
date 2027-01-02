package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException;
import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException.Problem;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.security.BrowserUiModel;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;

/** Rebuild only allowlisted, bounded, non-secret filter fields; never copy arbitrary request parameters. */
public final class HistoryFilterRecovery {
	private HistoryFilterRecovery() {
	}

	public record Option(String key, String label) { }
	public record Form(String action, String id, String source, boolean weather, boolean periods,
			String metric, String period, String from, String to, String preset, List<Option> metrics,
			List<HistoryUiController.PeriodOption> periodOptions, List<Option> presets, Map<String, String> errors) {
		public Form {
			metrics = List.copyOf(metrics);
			periodOptions = List.copyOf(periodOptions);
			presets = List.copyOf(presets);
			errors = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(errors));
		}

		public String quickUrl(String range) {
			var builder = UriComponentsBuilder.fromPath(action).queryParam("metric", metric).queryParam("range", range);
			if (periods) {
				builder.queryParam("period", period);
			}
			return builder.build().encode().toUriString();
		}

		public String label(String field) {
			return switch (field) {
				case "from" -> "Van";
				case "to" -> "Tot";
				case "metric" -> "Meetwaarde";
				case "period" -> "Aggregatie niveau";
				default -> "Rapportage venster";
			};
		}
	}

	public static ModelAndView view(HistoryFilterException failure, HttpServletRequest request, HttpServletResponse response) {
		String path = BrowserResponses.path(request);
		boolean weather = path.equals("/dashboard/weather/history");
		boolean periods = path.endsWith("/periods");
		var metrics = weather ? java.util.Arrays.stream(WeatherParameter.values()).map(WeatherField::of)
				.map(field -> new Option(field.key(), field.label())).toList()
				: HistoryMetric.ALL.stream().map(field -> new Option(field.key(), field.label() + " (" + field.unit() + ")")).toList();
		String metric = value(request, "metric", weather ? "ta" : "temperature");
		if (!weather) {
			metric = metric.toLowerCase(Locale.ROOT);
		}
		String selectedMetric = metric;
		if (metrics.stream().noneMatch(option -> option.key().equals(selectedMetric))) {
			metric = "";
		}
		String period = value(request, "period", "day").toLowerCase(Locale.ROOT);
		String selectedPeriod = period;
		if (HistoryUiController.periodOptions().stream().noneMatch(option -> option.key().equals(selectedPeriod))) {
			period = "";
		}
		String from = value(request, "from", failure.getFrom() == null ? "" : failure.getFrom().toString());
		String to = value(request, "to", failure.getTo() == null ? "" : failure.getTo().toString());
		var problems = new LinkedHashMap<String, String>();
		for (String field : List.of("metric", "period", "range", "from", "to")) {
			if (failure.getProblems().containsKey(field)) {
				problems.put(field, message(failure.getProblems().get(field), weather));
			}
		}
		var variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
		String source = !weather && variables instanceof Map<?, ?> map ? String.valueOf(map.get("deviceId")) : "";
		var presets = weather ? List.of(new Option("1h", "1 uur"), new Option("24h", "24 uur"), new Option("4d", "4 dagen"))
				: List.of(new Option("1h", "1 uur"), new Option("24h", "24 uur"), new Option("7d", "7 dagen"), new Option("30d", "30 dagen"));
		String preset = "custom";
		try {
			preset = HistoryWindowChoice.selected(value(request, "preset", ""), java.time.OffsetDateTime.parse(from).toInstant(),
					java.time.OffsetDateTime.parse(to).toInstant(), weather);
		} catch (java.time.DateTimeException invalid) {
			// Invalid boundaries cannot substantiate a named, pinned window.
		}
		var form = new Form(request.getContextPath() + path, weather ? "weather" : "history", source, weather, periods,
				metric, period, from, to, preset, metrics, HistoryUiController.periodOptions(), presets, Map.copyOf(problems));
		var result = new ModelAndView(BrowserResponses.isFragment(request) ? "dashboard/history-error :: content" : "dashboard/history-error");
		result.setStatus(HttpStatus.BAD_REQUEST);
		result.addObject("form", form);
		// Exception-handler models do not inherit the controller's @ModelAttribute model.
		var ui = new BrowserUiModel();
		var principal = request.getUserPrincipal();
		var authentication = principal instanceof Authentication auth ? auth : null;
		result.addObject("browserUsername", ui.username(principal));
		result.addObject("browserHome", ui.home(authentication));
		result.addObject("canManage", ui.canManage(authentication));
		result.addObject("canViewDashboard", ui.canViewDashboard(authentication));
		result.addObject("browserPath", ui.path(request));
		result.addObject("browserSection", ui.section(request));
		result.addObject("navigationSensors", request.getAttribute("navigationSensors") == null
				? List.of() : request.getAttribute("navigationSensors"));
		result.addObject("navigationSensorWarning", request.getAttribute("navigationSensorWarning"));
		result.addObject("_csrf", request.getAttribute("_csrf"));
		response.setHeader("Cache-Control", "no-store");
		response.setHeader("Vary", "HX-Request");
		return result;
	}

	private static String value(HttpServletRequest request, String name, String fallback) {
		String value = request.getParameter(name);
		return value == null ? fallback : value.length() <= 64 ? value : "";
	}

	private static String message(Problem problem, boolean weather) {
		return switch (problem) {
			case REQUIRED -> "Vul deze tijdgrens in; beide grenzen zijn verplicht.";
			case ISO_OFFSET -> "Gebruik ISO-8601 met UTC-offset, bijvoorbeeld 2026-10-25T02:30:00+02:00 (maximaal 64 tekens).";
			case AMSTERDAM_OFFSET -> "Deze lokale tijd en offset passen niet bij Europe/Amsterdam. Kies een bestaande tijd met de juiste offset.";
			case WHOLE_SECONDS -> "Gebruik hele seconden, zonder fractie na de seconden.";
			case STORAGE_RANGE -> weather ? "Gebruik een tijdstip van jaar 1000 tot en met 9999."
					: "Gebruik een tijdstip vanaf 1970-01-01T00:00:01Z en uiterlijk +10000-01-01T00:00:00Z.";
			case ORDER -> "Tot moet later zijn dan Van; Tot is exclusief.";
			case WINDOW_LENGTH -> "Verkort het tijdvak tot maximaal " + (weather ? "vier" : "366") + " verstreken dagen.";
			case METRIC -> "Kies een geldige meetwaarde.";
			case PERIOD -> "Kies een geldig aggregatie niveau.";
			case RANGE -> "Kies een geldig snel venster of vul beide concrete tijdgrenzen in.";
			case MIXED_WINDOW -> "Kies één snel venster of concrete tijdgrenzen, niet beide.";
			case POINT_LIMIT -> weather ? "Kies een korter venster: maximaal 600 bronpunten; er wordt niets afgekapt."
					: "Kies een korter rapportage venster: maximaal 600 grafiekpunten of periodes. Het aggregatie niveau blijft ongewijzigd.";
			case SAMPLE_LIMIT -> "Kies een korter rapportage venster: maximaal 50.000 metingen. Er wordt niets afgekapt.";
		};
	}
}
