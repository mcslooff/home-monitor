package nl.tufa.poc.bme680.heating.infrastructure.web;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/** Dutch wall-clock presentation; instants in bookmarks and calculations remain unchanged. */
public final class HeatingTimes {
	public static final ZoneId ZONE = ZoneId.of("Europe/Amsterdam");
	private static final Locale DUTCH = Locale.forLanguageTag("nl-NL");
	private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", DUTCH).withZone(ZONE);
	private HeatingTimes() { }

	public static Instant boundary(String text, String selectedOffset, String field, Map<String, String> errors) {
		if (text == null || text.isBlank()) {
			errors.put(field, "Kies een datum en tijd.");
			return null;
		}
		try {
			Instant instant;
			try {
				instant = OffsetDateTime.parse(text).toInstant(); // Existing exact bookmarks, including nanoseconds.
			} catch (DateTimeException noOffset) {
				var local = LocalDateTime.parse(text);
				var offsets = ZONE.getRules().getValidOffsets(local);
				if (offsets.isEmpty()) {
					errors.put(field, "Deze tijd bestaat niet door het ingaan van de zomertijd. Kies een andere tijd.");
					return null;
				}
				if (offsets.size() == 2 && selectedOffset.isEmpty()) {
					errors.put(field, "Deze tijd komt twee keer voor. Kies hieronder zomertijd of wintertijd.");
					return null;
				}
				var offset = offsets.size() == 1 ? offsets.getFirst() : ZoneOffset.of(selectedOffset);
				if (!offsets.contains(offset)) throw new IllegalArgumentException();
				instant = local.toInstant(offset);
			}
			if (instant.isBefore(Instant.EPOCH) || instant.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) throw new IllegalArgumentException();
			return instant;
		} catch (DateTimeException | IllegalArgumentException failure) {
			errors.put(field, "Kies een geldige datum en tijd.");
			return null;
		}
	}

	public static String local(Instant instant) { return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(instant.atZone(ZONE)); }
	public static String offset(Instant instant) { return ambiguous(local(instant)) ? ZONE.getRules().getOffset(instant).toString() : ""; }
	public static boolean ambiguous(String text) {
		try { return ZONE.getRules().getValidOffsets(LocalDateTime.parse(text)).size() == 2; }
		catch (DateTimeException invalid) { return false; }
	}

	public static String inputType(String text) {
		try { return LocalDateTime.parse(text).getNano() % 1_000_000 == 0 ? "datetime-local" : "text"; }
		catch (DateTimeException invalid) { return "text"; }
	}

	public static String display(Instant instant) {
		return instant == null ? "—" : DISPLAY.format(instant) + overlapLabel(instant);
	}

	public static String date(Instant instant) { return DateTimeFormatter.ofPattern("d MMM", DUTCH).withZone(ZONE).format(instant); }
	public static String clock(Instant instant) {
		return DateTimeFormatter.ofPattern("HH:mm", DUTCH).withZone(ZONE).format(instant) + overlapLabel(instant);
	}

	private static String overlapLabel(Instant instant) {
		if (!ambiguous(local(instant))) return "";
		return ZONE.getRules().getOffset(instant).equals(ZoneOffset.ofHours(2)) ? " (zomertijd)" : " (wintertijd)";
	}
}
