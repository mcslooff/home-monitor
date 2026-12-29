package nl.tufa.poc.bme680.remeha.domain.port;

import java.time.Instant;

public interface RemehaAuthStore {
	record State(long revision, String sealedSecret, boolean enabled, boolean authenticationBlocked,
			Instant nextAttemptAt, Instant validatedAt, RemehaAuthFailure.Reason lastFailure, Instant leaseUntil) {
		@Override
		public String toString() {
			return "RemehaAuthState[revision=" + revision + ", secrets=REDACTED]";
		}
	}

	record Claim(State state, String owner, Instant until, boolean validation) { }

	State read();
	/** Global DB lease/cooldown; no submitted credentials are passed into this operation. */
	Claim claim(long expectedRevision, boolean validation, Instant now);
	boolean complete(Claim claim, String sealedSecret, Instant now);
	void failed(Claim claim, RemehaAuthFailure.Reason reason, Instant now, Instant retryAt);
	/** Explicit enablement requires validated, unblocked credentials. Disable fences late results. */
	boolean setEnabled(long expectedRevision, boolean enabled);
	void authenticationRejected(long expectedRevision);
}
