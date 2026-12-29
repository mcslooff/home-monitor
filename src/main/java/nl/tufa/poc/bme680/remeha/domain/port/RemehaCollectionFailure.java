package nl.tufa.poc.bme680.remeha.domain.port;

import java.time.Instant;

/** Safe category and optional provider cooldown only, never response bodies, URLs or causes. */
public final class RemehaCollectionFailure extends RuntimeException {
	public enum Reason { AUTHENTICATION, RATE_LIMIT, REMOTE, TRANSPORT, RESPONSE, STORAGE }
	private final Reason reason;
	private final Instant retryAt;

	public RemehaCollectionFailure(Reason reason) {
		this(reason, null);
	}

	public RemehaCollectionFailure(Reason reason, Instant retryAt) {
		super("Remeha collection: " + reason.name());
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
