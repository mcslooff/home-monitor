package nl.tufa.poc.bme680.weather.domain.port;

import java.time.Instant;

import lombok.Getter;

/** Deliberately excludes response bodies, credentials, URLs and transport exception causes. */
@Getter
public final class WeatherReadFailure extends RuntimeException {
	public enum Reason {
		DISABLED, UNCONFIGURED, AUTHENTICATION, PAUSED, BUSY, REMOTE, TRANSPORT, RESPONSE, WINDOW
	}

	private final Reason reason;
	private final Instant retryAt;

	public WeatherReadFailure(Reason reason, Instant retryAt) {
		super("Weather read unavailable: " + reason.name());
		this.reason = reason;
		this.retryAt = retryAt;
	}
}
