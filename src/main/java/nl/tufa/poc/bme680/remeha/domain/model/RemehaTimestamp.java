package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;

/** Keeps the source offset/spelling. The upstream year-one sentinel is not a measurement time. */
public record RemehaTimestamp(String source, Instant instant, boolean sentinel) {
	public RemehaTimestamp {
		Objects.requireNonNull(source);
		var parsed = OffsetDateTime.parse(source);
		boolean expectedSentinel = parsed.getYear() == 1;
		if (sentinel != expectedSentinel
				|| (sentinel ? instant != null : !parsed.toInstant().equals(instant))) {
			throw new IllegalArgumentException("Invalid Remeha timestamp state");
		}
	}

	public static RemehaTimestamp parse(String source) {
		var parsed = OffsetDateTime.parse(source);
		boolean sentinel = parsed.getYear() == 1;
		return new RemehaTimestamp(source, sentinel ? null : parsed.toInstant(), sentinel);
	}
}
