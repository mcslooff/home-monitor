package nl.tufa.poc.bme680.remeha.domain.port;

import java.time.Instant;

/** Safe reason only: never retain provider bodies, request details or underlying causes. */
public final class RemehaAuthFailure extends RuntimeException {
	public enum Reason { INPUT, BUSY, STALE, DISABLED, AUTHENTICATION, TRANSPORT, REMOTE, RESPONSE, KEY, STORAGE }
	private final Reason reason;
	private final Instant retryAt;

	public RemehaAuthFailure(Reason reason) {
		this(reason, null);
	}

	public RemehaAuthFailure(Reason reason, Instant retryAt) {
		super("Remeha authentication: " + reason.name());
		this.reason = reason;
		this.retryAt = retryAt;
	}

	public Reason reason() {
		return reason;
	}

	public Instant retryAt() {
		return retryAt;
	}
}
