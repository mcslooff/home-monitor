package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingMetric;

/** Browser inputs translated to exact instants; application validation remains authoritative. */
public final class RemehaReadingFilters {
	private static final ZoneId ZONE = ZoneId.of("Europe/Amsterdam");
	private RemehaReadingFilters() { }

	public record Preset(String value, String label) { }
	public record Form(String selection, String metric, String zone, String granularity, String series,
			String from, String to, String fromOffset, String toOffset, Instant start, Instant end,
			String cursor, int maximumDays, List<Preset> presets, Map<String, String> errors) {
		public boolean valid() { return errors.isEmpty(); }
		public String fromType() { return inputType(from); }
		public String toType() { return inputType(to); }
		public boolean fromAmbiguous() { return ambiguous(from); }
		public boolean toAmbiguous() { return ambiguous(to); }
	}

	public static Form parse(Map<String, String[]> parameters, Instant now, boolean energy) {
		var errors = new LinkedHashMap<String, String>();
		parameters.forEach((key, values) -> {
			if (values.length != 1) errors.put("filters", "Kies elk filter één keer.");
			if (values.length == 1 && values[0].length() > 1024) errors.put("filters", "Deze filterwaarde is te lang.");
		});
		String metric = "WATER_PRESSURE";
		String zone = null;
		String granularity = "DAILY";
		String series = "HEATING_CONSUMED";
		if (energy) {
			try {
				series = RemehaEnergySeries.valueOf(value(parameters, "series", series)).name();
			} catch (IllegalArgumentException failure) {
				errors.put("series", "Kies een geldige energiereeks.");
			}
		}
		try {
			granularity = Granularity.valueOf(value(parameters, "granularity", "DAILY")).name();
		} catch (IllegalArgumentException failure) {
			errors.put("granularity", "Kies DAILY, MONTHLY of YEARLY.");
		}
		if (!energy) {
			try {
				String selection = value(parameters, "selection", null);
				if (selection != null && (parameters.containsKey("metric") || parameters.containsKey("zone"))) {
					throw new IllegalArgumentException("Conflicting selection");
				}
				String[] parts = selection == null ? new String[]{
						value(parameters, "metric", "WATER_PRESSURE"), value(parameters, "zone", "")}
						: selection.split(":", -1);
				if (parts.length > 2) throw new IllegalArgumentException("Invalid selection");
				var selected = RemehaReadingMetric.valueOf(parts[0]);
				String selectedZone = parts.length == 2 && !parts[1].isEmpty() ? parts[1] : null;
				if (selected.scope() == RemehaReadingMetric.Scope.APPLIANCE) {
					if (selectedZone != null) throw new IllegalArgumentException("Unexpected zone");
				} else {
					RemehaReadingKey.identity(selectedZone);
				}
				metric = selected.name();
				zone = selectedZone;
			} catch (IllegalArgumentException failure) {
				errors.put("metric", "Kies een meetwaarde met de bijbehorende apparaat- of zonecontext.");
			}
		}
		int maximum = energy ? ReadRemeha.energyMaximumDays(Granularity.valueOf(granularity)) : ReadRemeha.HISTORY_MAXIMUM_DAYS;
		int defaultDays = energy ? ReadRemeha.energyDefaultDays(Granularity.valueOf(granularity)) : 1;
		String range = value(parameters, "range", "");
		String from = value(parameters, "from", "");
		String to = value(parameters, "to", "");
		String fromOffset = value(parameters, "fromOffset", "");
		String toOffset = value(parameters, "toOffset", "");
		Instant start = null;
		Instant end = null;
		if (!range.isEmpty() || (!parameters.containsKey("from") && !parameters.containsKey("to"))) {
			int days = switch (range) {
				case "" -> defaultDays;
				case "24h" -> 1;
				case "7d" -> 7;
				case "31d" -> 31;
				case "180d" -> 180;
				case "730d" -> 730;
				default -> 0;
			};
			if (days == 0 || days > maximum) {
				errors.put("range", "Kies een periode van maximaal " + maximum + " dagen voor deze categorie.");
			} else {
				end = now.truncatedTo(ChronoUnit.SECONDS);
				start = end.minus(Duration.ofDays(days));
				from = local(start);
				to = local(end);
				fromOffset = offset(start);
				toOffset = offset(end);
			}
		} else {
			start = boundary(from, fromOffset, "from", errors);
			end = boundary(to, toOffset, "to", errors);
			if (start != null) { from = local(start); fromOffset = offset(start); }
			if (end != null) { to = local(end); toOffset = offset(end); }
		}
		if (start != null && end != null && (!start.isBefore(end)
				|| Duration.between(start, end).compareTo(Duration.ofDays(maximum)) > 0)) {
			errors.put("to", "Kies een eindtijd na de begintijd en een periode van maximaal " + maximum + " dagen.");
		}
		String cursor = value(parameters, energy ? "after" : "before", null);
		if (cursor != null) {
			try {
				var at = OffsetDateTime.parse(cursor).toInstant();
				if (start == null || end == null || at.isBefore(start) || !at.isBefore(end)) {
					throw new IllegalArgumentException("Invalid cursor");
				}
			} catch (DateTimeException | IllegalArgumentException failure) {
				errors.put("filters", "Deze vervolglink past niet bij de periode. Toon de selectie opnieuw zonder vervolglink.");
			}
		}
		var presets = List.of(new Preset("24h", "Laatste 24 uur"), new Preset("7d", "Laatste 7 dagen"),
				new Preset("31d", "Laatste 31 dagen"), new Preset("180d", "Laatste 180 dagen"),
				new Preset("730d", "Laatste 730 dagen")).stream()
				.filter(p -> switch (p.value()) {
					case "24h" -> true;
					case "7d" -> maximum >= 7;
					case "31d" -> maximum >= 31;
					case "180d" -> maximum >= 180;
					default -> maximum >= 730;
				}).toList();
		return new Form(metric + (zone == null ? "" : ":" + zone), metric, zone, granularity, series,
				from, to, fromOffset, toOffset, start, end, cursor, maximum, presets, Map.copyOf(errors));
	}

	private static Instant boundary(String text, String selectedOffset, String field, Map<String, String> errors) {
		try {
			Instant instant;
			try {
				// Preserve old bookmarked offset-based requests exactly, including subsecond precision.
				instant = OffsetDateTime.parse(text).toInstant();
			} catch (DateTimeException notOffset) {
				var local = LocalDateTime.parse(text);
				var offsets = ZONE.getRules().getValidOffsets(local);
				if (offsets.isEmpty()) {
					errors.put(field, "Deze lokale tijd bestaat niet door de overgang naar zomertijd. Kies een andere tijd.");
					return null;
				}
				if (offsets.size() == 2 && selectedOffset.isEmpty()) {
					errors.put(field, "Deze tijd komt twee keer voor. Kies zomertijd (+02:00) of wintertijd (+01:00).");
					return null;
				}
				// Outside an overlap, the local date determines the offset. An old form's offset must not shift it.
				ZoneOffset offset = offsets.size() == 1 ? offsets.getFirst() : ZoneOffset.of(selectedOffset);
				if (!offsets.contains(offset)) throw new IllegalArgumentException("Invalid overlap choice");
				instant = local.toInstant(offset);
			}
			if (instant.isBefore(Instant.parse("1000-01-01T00:00:00Z"))
					|| instant.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
				throw new IllegalArgumentException("Out of range");
			}
			return instant;
		} catch (DateTimeException | IllegalArgumentException failure) {
			errors.put(field, "Kies een geldige datum en tijd.");
			return null;
		}
	}

	private static String value(Map<String, String[]> parameters, String key, String fallback) {
		var values = parameters.get(key);
		return values == null || values.length == 0 ? fallback : values[0].length() > 1024 ? "" : values[0];
	}

	private static String local(Instant value) {
		return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(value.atZone(ZONE));
	}

	private static String offset(Instant value) {
		return ZONE.getRules().getValidOffsets(value.atZone(ZONE).toLocalDateTime()).size() == 2
				? ZONE.getRules().getOffset(value).toString() : "";
	}

	private static String inputType(String value) {
		try {
			// Native datetime-local controls cannot represent fractions smaller than milliseconds.
			return LocalDateTime.parse(value).getNano() % 1_000_000 == 0 ? "datetime-local" : "text";
		} catch (DateTimeException failure) {
			return "datetime-local";
		}
	}

	private static boolean ambiguous(String value) {
		try {
			return ZONE.getRules().getValidOffsets(LocalDateTime.parse(value)).size() == 2;
		} catch (DateTimeException failure) {
			return false;
		}
	}
}
