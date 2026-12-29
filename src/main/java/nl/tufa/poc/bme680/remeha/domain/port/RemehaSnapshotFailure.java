package nl.tufa.poc.bme680.remeha.domain.port;

/** Fixed reason only: no payload, identifiers, SQL or underlying exception details. */
public final class RemehaSnapshotFailure extends RuntimeException {
	public enum Reason { INVALID, TOO_LARGE, CONFLICT, STORAGE, READ, CORRUPT }
	private final Reason reason;

	public RemehaSnapshotFailure(Reason reason) {
		super("Remeha snapshot: " + reason.name());
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
