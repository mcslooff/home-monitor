package nl.tufa.poc.bme680.remeha.domain.port;

/** Safe reason only: never retain provider bodies, request details or underlying causes. */
public final class RemehaAuthFailure extends RuntimeException {
	public enum Reason { INPUT, BUSY, STALE, DISABLED, AUTHENTICATION, TRANSPORT, REMOTE, RESPONSE, KEY, STORAGE }
	private final Reason reason;

	public RemehaAuthFailure(Reason reason) {
		super("Remeha authentication: " + reason.name());
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
