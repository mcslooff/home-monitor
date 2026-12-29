package nl.tufa.poc.bme680.remeha.application;

import java.time.Clock;
import java.time.Instant;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSecret;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthenticator;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSecretVault;

/** No scheduler, startup login, password fallback or implicit retry. ADMIN authorization belongs at the UI boundary. */
@RequiredArgsConstructor
public final class RemehaAuthentication {
	private final RemehaAuthenticator authenticator;
	private final RemehaSecretVault vault;
	private final RemehaAuthStore store;
	private final Clock clock;

	public record Status(long revision, boolean configured, boolean enabled, boolean authenticationBlocked,
			Instant nextAttemptAt, Instant validatedAt, Reason lastFailure, boolean operationInProgress) { }

	public record Access(String token, long revision) {
		@Override
		public String toString() {
			return "RemehaAccess[REDACTED]";
		}
	}

	public Status status() {
		var state = store.read();
		return new Status(state.revision(), state.sealedSecret() != null, state.enabled(),
				state.authenticationBlocked(), state.nextAttemptAt(), state.validatedAt(), state.lastFailure(),
				state.leaseUntil() != null && clock.instant().isBefore(state.leaseUntil()));
	}

	public Status validateAndSave(long expectedRevision, String account, String password) {
		if (account == null || account.isBlank() || account.length() > 254
				|| password == null || password.isEmpty() || password.length() > 1024) {
			throw new RemehaAuthFailure(Reason.INPUT);
		}
		vault.checkKey();
		var claim = store.claim(expectedRevision, true, clock.instant());
		try {
			var tokens = authenticator.login(account, password);
			complete(claim, new RemehaSecret(account, password, tokens));
			return status();
		} catch (RemehaAuthFailure failure) {
			store.failed(claim, failure.reason(), clock.instant(), failure.retryAt());
			throw failure;
		}
	}

	public Status setEnabled(long expectedRevision, boolean enabled) {
		if (enabled) {
			// A missing/wrong key must not turn a previously configured record into an active integration.
			var state = store.read();
			if (state.revision() != expectedRevision) {
				throw new RemehaAuthFailure(Reason.STALE);
			}
			if (state.sealedSecret() == null) {
				throw new RemehaAuthFailure(Reason.DISABLED);
			}
			if (state.authenticationBlocked()) {
				throw new RemehaAuthFailure(Reason.AUTHENTICATION);
			}
			vault.open(state.sealedSecret());
		}
		if (!store.setEnabled(expectedRevision, enabled)) {
			throw new RemehaAuthFailure(Reason.STALE);
		}
		return status();
	}

	/** Called by the collector, not by a browser. Returns a revision for fencing rejected API responses. */
	public Access access() {
		var state = store.read();
		if (!state.enabled() || state.sealedSecret() == null) {
			throw new RemehaAuthFailure(Reason.DISABLED);
		}
		if (state.authenticationBlocked()) {
			throw new RemehaAuthFailure(Reason.AUTHENTICATION);
		}
		if (clock.instant().isBefore(state.nextAttemptAt())) {
			throw new RemehaAuthFailure(Reason.BUSY);
		}
		RemehaSecret secret;
		try {
			secret = vault.open(state.sealedSecret());
		} catch (RemehaAuthFailure failure) {
			store.authenticationRejected(state.revision());
			throw failure;
		}
		if (secret.tokens().expiresAt().isAfter(clock.instant().plusSeconds(60))) {
			return new Access(secret.tokens().accessToken(), state.revision());
		}
		var claim = store.claim(state.revision(), false, clock.instant());
		try {
			var tokens = authenticator.refresh(secret.tokens().refreshToken());
			complete(claim, new RemehaSecret(secret.account(), secret.password(), tokens));
			return new Access(tokens.accessToken(), claim.state().revision() + 1);
		} catch (RemehaAuthFailure failure) {
			store.failed(claim, failure.reason(), clock.instant(), failure.retryAt());
			throw failure;
		}
	}

	public void authenticationRejected(long revision) {
		store.authenticationRejected(revision);
	}

	private void complete(RemehaAuthStore.Claim claim, RemehaSecret secret) {
		if (!secret.tokens().expiresAt().isAfter(clock.instant().plusSeconds(60))) {
			throw new RemehaAuthFailure(Reason.RESPONSE);
		}
		if (!store.complete(claim, vault.seal(secret), clock.instant())) {
			throw new RemehaAuthFailure(Reason.STALE);
		}
	}
}
