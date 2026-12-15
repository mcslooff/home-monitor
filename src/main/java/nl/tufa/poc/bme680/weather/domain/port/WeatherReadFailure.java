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
	private final Integer httpStatus;

	public WeatherReadFailure(Reason reason, Instant retryAt) {
		this(reason, retryAt, null);
	}

	public WeatherReadFailure(Reason reason, Instant retryAt, Integer httpStatus) {
		super("Weather read unavailable: " + reason.name());
		if (httpStatus != null && (httpStatus < 100 || httpStatus > 599)) {
			throw new IllegalArgumentException("Invalid HTTP status");
		}
		this.reason = reason;
		this.retryAt = retryAt;
		this.httpStatus = httpStatus;
	}
}
