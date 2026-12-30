package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;

/** Lock order is always authentication -> collection. No HTTP or nested transaction under either lock. */
@Repository
@RequiredArgsConstructor
public class JdbcRemehaCollectionStore implements RemehaCollectionStore {
	private final JdbcTemplate jdbc;
	private final PlatformTransactionManager transactions;
	private final JdbcRemehaSnapshotRepository snapshots;

	@Override
	public Status status() {
		return transaction(() -> load(false).status());
	}

	@Override
	public Optional<Claim> claim(Instant now) {
		return transaction(() -> {
			var state = load(true);
			var status = state.status();
			if (state.enabled() && state.owner() != null && !now.isBefore(status.leaseUntil())) {
				// An unfinished request may have received an auth rejection that could not be persisted.
				// Never silently retry that uncertain result after DB recovery, process death or restart.
				jdbc.update("""
						UPDATE remeha_authentication SET authentication_blocked=TRUE,revision=revision+1,
						lease_owner=NULL,lease_until_ms=0,last_failure='AUTHENTICATION' WHERE id=1
						""");
				jdbc.update("""
						UPDATE remeha_collection SET outcome='AUTHENTICATION',lease_owner=NULL,lease_until_ms=0,
						completed_owner=NULL WHERE id=1
						""");
				return Optional.empty();
			}
			if (!state.allowed() || now.isBefore(state.authNext()) || now.isBefore(status.nextAttemptAt())
					|| status.leaseUntil() != null && now.isBefore(status.leaseUntil())) {
				return Optional.empty();
			}
			String owner = UUID.randomUUID().toString();
			Instant until = now.plusSeconds(120);
			jdbc.update("""
					UPDATE remeha_collection SET outcome='RUNNING',attempted_at_ms=?,lease_owner=?,lease_until_ms=?,
					next_attempt_ms=?,completed_owner=NULL WHERE id=1
					""", now.toEpochMilli(), owner, until.toEpochMilli(), until.toEpochMilli());
			return Optional.of(new Claim(status.sourceId(), owner, until));
		});
	}

	@Override
	public boolean current(Claim claim, long revision, Instant now) {
		return transaction(() -> {
			var state = load(false);
			return owns(state, claim, now, false) && state.allowed() && state.revision() == revision;
		});
	}

	@Override
	public boolean succeeded(Claim claim, long revision, RemehaSnapshot snapshot, Instant now, Duration interval) {
		return complete(claim, revision, snapshot, null, now, interval);
	}

	@Override
	public boolean succeededWithEnergy(Claim claim, long revision, RemehaSnapshot snapshot,
			RemehaEnergyAttempt energy, Instant now, Duration interval) {
		if (!energy.request().sourceId().equals(snapshot.sourceId())
				|| snapshot.dashboard().appliances().stream().noneMatch(a -> a.applianceId().equals(energy.request().applianceId())
				&& RemehaField.present(true).equals(a.capabilities().get("capabilityEnergyConsumption")))) {
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
		return complete(claim, revision, snapshot, energy, now, interval);
	}

	private boolean complete(Claim claim, long revision, RemehaSnapshot snapshot,
			RemehaEnergyAttempt energy, Instant now, Duration interval) {
		if (!snapshot.sourceId().equals(claim.sourceId())) {
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
		// The package-private repository guard runs inside BOTH its insert and idempotent-replay transactions.
		return snapshots.storeGuarded(snapshot, () -> {
			var state = load(true);
			if (!owns(state, claim, now, true) || !state.allowed() || state.revision() != revision) {
				return false;
			}
			if (claim.owner().equals(state.completedOwner())) {
				return true; // Lost acknowledgement: do not advance backoff, revision or scheduling twice.
			}
			int failures = 0;
			Instant next = now.plus(interval);
			String outcome = "SUCCESS";
			if (energy != null) {
				new JdbcRemehaEnergyRepository(jdbc, transactions).apply(energy, now);
				if (energy.failure() != null) {
					failures = Math.min(7, state.status().failures() + 1);
					Instant backoff = now.plusSeconds(Math.min(3600, 60L << (failures - 1)));
					if (energy.failure() == Reason.RATE_LIMIT && backoff.isBefore(now.plusSeconds(300))) {
						backoff = now.plusSeconds(300);
					}
					if (energy.retryAt() != null && backoff.isBefore(energy.retryAt())) {
						backoff = energy.retryAt();
					}
					if (next.isBefore(backoff)) {
						next = backoff;
					}
					outcome = energy.failure().name();
					if (energy.failure() == Reason.AUTHENTICATION) {
						jdbc.update("""
								UPDATE remeha_authentication SET authentication_blocked=TRUE,revision=revision+1,
								lease_owner=NULL,lease_until_ms=0,last_failure='AUTHENTICATION' WHERE id=1 AND revision=?
								""", revision);
					}
				}
			}
			jdbc.update("""
					UPDATE remeha_collection SET outcome=?,succeeded_at_ms=?,next_attempt_ms=?,failures=?,
					lease_owner=NULL,lease_until_ms=0,completed_owner=? WHERE id=1
					""", outcome, snapshot.dashboard().collectedAt().toEpochMilli(), next.toEpochMilli(), failures, claim.owner());
			return true;
		}).isPresent();
	}

	@Override
	public void failed(Claim claim, Long revision, Reason reason, Instant retryAt, Instant now) {
		transaction(() -> {
			var state = load(true);
			if (!owns(state, claim, now, true) || !state.enabled()) {
				return null;
			}
			if (reason == Reason.AUTHENTICATION && revision != null && state.revision() == revision) {
				jdbc.update("""
						UPDATE remeha_authentication SET authentication_blocked=TRUE,revision=revision+1,
						lease_owner=NULL,lease_until_ms=0,last_failure='AUTHENTICATION' WHERE id=1 AND revision=?
						""", revision);
			}
			int failures = Math.min(7, state.status().failures() + 1);
			Instant next = now.plusSeconds(Math.min(3600, 60L << (failures - 1)));
			if (reason == Reason.RATE_LIMIT && next.isBefore(now.plusSeconds(300))) {
				next = now.plusSeconds(300);
			}
			if (retryAt != null && next.isBefore(retryAt)) {
				next = retryAt;
			}
			jdbc.update("""
					UPDATE remeha_collection SET outcome=?,next_attempt_ms=?,failures=?,
					lease_owner=NULL,lease_until_ms=0,completed_owner=NULL WHERE id=1
					""", reason.name(), next.toEpochMilli(), failures);
			return null;
		});
	}

	@Override
	public void deferred(Claim claim, Instant now) {
		transaction(() -> {
			var state = load(true);
			if (owns(state, claim, now, false)) {
				jdbc.update("""
						UPDATE remeha_collection SET outcome='WAITING',lease_owner=NULL,lease_until_ms=0 WHERE id=1
						""");
			}
			return null;
		});
	}

	private boolean owns(State state, Claim claim, Instant now, boolean replay) {
		return state.status().sourceId().equals(claim.sourceId())
				&& (claim.owner().equals(state.owner()) && now.isBefore(claim.until())
				|| replay && claim.owner().equals(state.completedOwner()));
	}

	private State load(boolean lock) {
		// Read/lock authentication FIRST, consistently with ADMIN validation/consent changes.
		var auth = jdbc.query("SELECT revision,enabled,authentication_blocked,lease_owner,next_attempt_ms,sealed_secret IS NOT NULL "
				+ "FROM remeha_authentication WHERE id=1" + (lock ? " FOR UPDATE" : ""),
				(r, i) -> new Auth(r.getLong(1), r.getBoolean(2), r.getBoolean(3), r.getString(4) != null,
						Instant.ofEpochMilli(r.getLong(5)), r.getBoolean(6))).getFirst();
		return jdbc.query("SELECT * FROM remeha_collection WHERE id=1" + (lock ? " FOR UPDATE" : ""),
				(r, i) -> new State(new Status(r.getString("source_id"),
						!auth.enabled() ? Outcome.DISABLED : auth.blocked() ? Outcome.AUTHENTICATION
								: Outcome.valueOf(r.getString("outcome")),
						instant(r.getObject("attempted_at_ms")), instant(r.getObject("succeeded_at_ms")),
						Instant.ofEpochMilli(r.getLong("next_attempt_ms")),
						r.getLong("lease_until_ms") == 0 ? null : Instant.ofEpochMilli(r.getLong("lease_until_ms")),
						r.getInt("failures")), auth.revision(), auth.enabled(),
						auth.enabled() && auth.configured() && !auth.blocked() && !auth.busy(), auth.next(),
						r.getString("lease_owner"), r.getString("completed_owner"))).getFirst();
	}

	private Instant instant(Object value) {
		return value == null ? null : Instant.ofEpochMilli(((Number) value).longValue());
	}

	private <T> T transaction(Supplier<T> operation) {
		try {
			var tx = new TransactionTemplate(transactions);
			tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
			tx.setTimeout(5);
			return tx.execute(status -> operation.get());
		} catch (RuntimeException failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.COLLECTION_TRANSACTION, failure);
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
	}

	private record Auth(long revision, boolean enabled, boolean blocked, boolean busy, Instant next, boolean configured) { }
	private record State(Status status, long revision, boolean enabled, boolean allowed, Instant authNext,
			String owner, String completedOwner) { }
}
