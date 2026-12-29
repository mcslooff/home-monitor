package nl.tufa.poc.bme680.remeha;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

public final class RemehaTestClock extends Clock {
	private volatile Instant now = Instant.parse("2026-12-29T14:00:00.123456789Z");

	public void advance(long seconds) {
		now = now.plusSeconds(seconds);
	}

	@Override
	public ZoneId getZone() {
		return ZoneOffset.UTC;
	}

	@Override
	public Clock withZone(ZoneId zone) {
		return this;
	}

	@Override
	public Instant instant() {
		return now;
	}
}
