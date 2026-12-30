package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthStore;

@Repository
@RequiredArgsConstructor
public class JdbcRemehaAuthStore implements RemehaAuthStore {
	private final JdbcTemplate jdbc;
	private final PlatformTransactionManager transactions;

	@Override
	public State read() {
		return transaction(() -> load(false));
	}

	@Override
	public Claim claim(long expectedRevision, boolean validation, Instant now) {
		return transaction(() -> {
			var state = load(true);
			if (state.revision() != expectedRevision) {
				throw new RemehaAuthFailure(Reason.STALE);
			}
			if (!validation && (!state.enabled() || state.authenticationBlocked() || state.sealedSecret() == null)) {
				throw new RemehaAuthFailure(Reason.AUTHENTICATION);
			}
			long leaseUntil = jdbc.query("SELECT lease_until_ms FROM remeha_authentication WHERE id=1",
					(r, i) -> r.getLong(1)).getFirst();
			if (now.isBefore(state.nextAttemptAt()) || now.toEpochMilli() < leaseUntil) {
				throw new RemehaAuthFailure(Reason.BUSY);
			}
			String owner = UUID.randomUUID().toString();
			Instant until = now.plusSeconds(90);
			// Pessimistic refresh pause survives a process dying with an uncertain token rotation.
			jdbc.update("""
					UPDATE remeha_authentication SET revision=revision+1,lease_owner=?,lease_until_ms=?,
					next_attempt_ms=?,authentication_blocked=? WHERE id=1
					""", owner, until.toEpochMilli(), until.toEpochMilli(), !validation || state.authenticationBlocked());
			if (validation) {
				cancelCollection("WAITING");
			}
			return new Claim(new State(state.revision() + 1, state.sealedSecret(), state.enabled(),
					state.authenticationBlocked(), until, state.validatedAt(), state.lastFailure(), until), owner, until, validation);
		});
	}

	@Override
	public boolean complete(Claim claim, String sealedSecret, Instant now) {
		if (sealedSecret == null || sealedSecret.length() > 90000) {
			throw new RemehaAuthFailure(Reason.STORAGE);
		}
		return transaction(() -> {
			boolean completed = jdbc.update("""
				UPDATE remeha_authentication SET revision=revision+1,sealed_secret=?,
				enabled=?,authentication_blocked=FALSE,next_attempt_ms=?,lease_owner=NULL,lease_until_ms=0,
				failures=0,last_failure=NULL,validated_at_ms=CASE WHEN ? THEN ? ELSE validated_at_ms END
				WHERE id=1 AND revision=? AND lease_owner=? AND lease_until_ms>?
				""", sealedSecret, !claim.validation() && claim.state().enabled(),
				now.plusSeconds(claim.validation() ? 60 : 5).toEpochMilli(), claim.validation(), now.toEpochMilli(),
				claim.state().revision(), claim.owner(), now.toEpochMilli()) == 1;
			if (completed && claim.validation()) {
				jdbc.update("""
						UPDATE remeha_collection SET source_id=?,outcome='DISABLED',attempted_at_ms=NULL,
						succeeded_at_ms=NULL,failures=0,lease_owner=NULL,lease_until_ms=0,completed_owner=NULL WHERE id=1
						""", "remeha-" + UUID.randomUUID());
			}
			return completed;
		});
	}

	@Override
	public void failed(Claim claim, Reason reason, Instant now, Instant retryAt) {
		transaction(() -> {
			var state = load(true);
			if (state.revision() != claim.state().revision()) {
				return null;
			}
			int failures = jdbc.query("SELECT failures FROM remeha_authentication WHERE id=1",
					(r, i) -> r.getInt(1)).getFirst();
			int nextFailures = Math.min(4, failures + 1);
			boolean terminal = reason != Reason.TRANSPORT && reason != Reason.REMOTE;
			boolean blocked = claim.validation() ? claim.state().authenticationBlocked() : terminal;
			Instant next = now.plusSeconds(60L << nextFailures);
			if (retryAt != null && next.isBefore(retryAt)) {
				next = retryAt;
			}
			jdbc.update("""
					UPDATE remeha_authentication SET revision=revision+1,authentication_blocked=?,
					next_attempt_ms=?,lease_owner=NULL,lease_until_ms=0,failures=?,last_failure=?
					WHERE id=1 AND revision=? AND lease_owner=?
					""", blocked, next.toEpochMilli(), nextFailures, reason.name(),
					claim.state().revision(), claim.owner());
			return null;
		});
	}

	@Override
	public boolean setEnabled(long expectedRevision, boolean enabled) {
		return transaction(() -> {
			boolean changed = jdbc.update("""
				UPDATE remeha_authentication SET enabled=?,revision=revision+1,lease_owner=NULL,lease_until_ms=0
				WHERE id=1 AND revision=?
				AND (?=FALSE OR (sealed_secret IS NOT NULL AND authentication_blocked=FALSE AND lease_owner IS NULL))
				""", enabled, expectedRevision, enabled) == 1;
			if (changed) {
				cancelCollection(enabled ? "WAITING" : "DISABLED");
			}
			return changed;
		});
	}

	private void cancelCollection(String outcome) {
		// Consent/configuration changes fence late work but never erase a provider cooldown.
		jdbc.update("""
				UPDATE remeha_collection SET outcome=?,lease_owner=NULL,lease_until_ms=0,completed_owner=NULL WHERE id=1
				""", outcome);
	}

	@Override
	public void authenticationRejected(long expectedRevision) {
		transaction(() -> {
			jdbc.update("""
					UPDATE remeha_authentication SET authentication_blocked=TRUE,revision=revision+1,
					lease_owner=NULL,lease_until_ms=0,last_failure='AUTHENTICATION'
					WHERE id=1 AND revision=?
					""", expectedRevision);
			return null;
		});
	}

	private State load(boolean lock) {
		return jdbc.query("SELECT * FROM remeha_authentication WHERE id=1" + (lock ? " FOR UPDATE" : ""),
				(r, i) -> new State(r.getLong("revision"), r.getString("sealed_secret"), r.getBoolean("enabled"),
						r.getBoolean("authentication_blocked"), Instant.ofEpochMilli(r.getLong("next_attempt_ms")),
						r.getObject("validated_at_ms") == null ? null : Instant.ofEpochMilli(r.getLong("validated_at_ms")),
						r.getString("last_failure") == null ? null : Reason.valueOf(r.getString("last_failure")),
						r.getLong("lease_until_ms") == 0 ? null : Instant.ofEpochMilli(r.getLong("lease_until_ms")))).getFirst();
	}

	private <T> T transaction(Supplier<T> operation) {
		try {
			var tx = new TransactionTemplate(transactions);
			tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
			tx.setTimeout(2);
			return tx.execute(status -> operation.get());
		} catch (RemehaAuthFailure failure) {
			throw failure;
		} catch (RuntimeException failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.AUTH_TRANSACTION, failure);
			throw new RemehaAuthFailure(Reason.STORAGE);
		}
	}
}
