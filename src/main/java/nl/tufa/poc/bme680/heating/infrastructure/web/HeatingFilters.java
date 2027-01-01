package nl.tufa.poc.bme680.heating.infrastructure.web;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow;

public record HeatingFilters(String source, String selection, String sensor, String from, String to,
		String fromOffset, String toOffset, AnalysisWindow window, Map<String, String> errors, boolean preset) {
	private static final Set<String> ALLOWED = Set.of("source", "selection", "sensor", "from", "to", "fromOffset", "toOffset", "preset");
	public HeatingFilters { errors = Map.copyOf(errors); }
	public boolean valid() { return errors.isEmpty(); }
	public String fromType() { return HeatingTimes.inputType(from); }
	public String toType() { return HeatingTimes.inputType(to); }
	public boolean fromAmbiguous() { return HeatingTimes.ambiguous(from); }
	public boolean toAmbiguous() { return HeatingTimes.ambiguous(to); }
	public boolean periodOpen() { return errors.containsKey("from") || errors.containsKey("to"); }

	public static HeatingFilters parse(Map<String, String[]> parameters, Instant now) {
		var errors = new LinkedHashMap<String, String>();
		parameters.forEach((key, values) -> {
			if (!ALLOWED.contains(key) || values.length != 1 || values[0].length() > 1024) {
				errors.put("filters", "Een keuze is niet goed ontvangen. Controleer je selectie.");
			}
		});
		String source = value(parameters, "source");
		String selection = value(parameters, "selection");
		String sensor = value(parameters, "sensor");
		String from = value(parameters, "from");
		String to = value(parameters, "to");
		String preset = value(parameters, "preset");
		String fromOffset = value(parameters, "fromOffset");
		String toOffset = value(parameters, "toOffset");
		if (fromOffset == null) fromOffset = "";
		if (toOffset == null) toOffset = "";
		if (source != null && !source.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) errors.put("selection", "Kies je ruimte opnieuw.");
		if (selection != null && !selection.matches("[a-f0-9]{64}")) errors.put("selection", "Kies een ruimte uit de lijst.");
		if (sensor != null && !sensor.matches("[A-Za-z0-9_-]{1,64}")) errors.put("sensor", "Kies een sensor uit de lijst of kies Geen.");
		AnalysisWindow window = null;
		try {
			if (preset != null || from == null && to == null) {
				int days = switch (preset == null ? "24h" : preset) {
					case "24h" -> 1;
					case "7d" -> 7;
					case "31d" -> 31;
					default -> throw new IllegalArgumentException();
				};
				var end = now.truncatedTo(ChronoUnit.SECONDS);
				window = new AnalysisWindow(end.minus(Duration.ofDays(days)), end);
				from = HeatingTimes.local(window.from());
				to = HeatingTimes.local(window.to());
				fromOffset = HeatingTimes.offset(window.from());
				toOffset = HeatingTimes.offset(window.to());
			} else {
				var start = HeatingTimes.boundary(from, fromOffset, "from", errors);
				var end = HeatingTimes.boundary(to, toOffset, "to", errors);
				if (start != null) { from = HeatingTimes.local(start); fromOffset = HeatingTimes.offset(start); }
				if (end != null) { to = HeatingTimes.local(end); toOffset = HeatingTimes.offset(end); }
				if (start != null && end != null) window = new AnalysisWindow(start, end);
			}
		} catch (RuntimeException invalid) {
			errors.put("to", "Kies een eindtijd na de begintijd, met maximaal 31 dagen ertussen.");
		}
		return new HeatingFilters(source, selection, sensor, from == null ? "" : from, to == null ? "" : to,
				fromOffset, toOffset, window, errors, preset != null);
	}

	private static String value(Map<String, String[]> values, String name) {
		var array = values.get(name);
		if (array == null || array.length == 0 || array[0].isBlank()) return null;
		return array[0].length() > 1024 ? array[0].substring(0, 1024) : array[0];
	}
}
