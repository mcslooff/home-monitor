package nl.tufa.poc.bme680.remeha.infrastructure.api;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/** Bounded parsing shared by dashboard and token responses. A huge numeric delay conservatively holds requests. */
public final class RemehaRetryAfter {
	private RemehaRetryAfter() { }

	public static Instant parse(String header, Instant now) {
		if (header == null || header.length() > 128) {
			return null;
		}
		String text = header.trim();
		try {
			if (text.matches("[0-9]+")) {
				if (text.length() > 10) {
					return Instant.ofEpochMilli(Long.MAX_VALUE);
				}
				return now.plusSeconds(Long.parseLong(text));
			}
			return ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
		} catch (RuntimeException invalid) {
			return null;
		}
	}
}
