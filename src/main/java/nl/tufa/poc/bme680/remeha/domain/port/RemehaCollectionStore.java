package nl.tufa.poc.bme680.remeha.domain.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;

public interface RemehaCollectionStore {
	enum Outcome { WAITING, DISABLED, RUNNING, SUCCESS, AUTHENTICATION, RATE_LIMIT, REMOTE, TRANSPORT, RESPONSE, STORAGE }

	record Status(String sourceId, Outcome outcome, Instant attemptedAt, Instant succeededAt,
			Instant nextAttemptAt, Instant leaseUntil, int failures) { }

	record Claim(String sourceId, String owner, Instant until) { }

	Status status();
	/** Atomically checks consent/authentication/cooldowns and acquires the only collection lease. */
	Optional<Claim> claim(Instant now);
	boolean current(Claim claim, long authenticationRevision, Instant now);
	void deferred(Claim claim, Instant now);
	/** Fences consent/account/revision and commits snapshot + successful status in the SAME short transaction. */
	boolean succeeded(Claim claim, long authenticationRevision, RemehaSnapshot snapshot, Instant now, Duration interval);
	/** Same fence/transaction, with at most ONE capability-gated energy outcome, including a safe failure. */
	boolean succeededWithEnergy(Claim claim, long authenticationRevision, RemehaSnapshot snapshot,
			RemehaEnergyAttempt energy, Instant now, Duration interval);
	/** Authentication rejection also durably blocks the matching authentication revision. */
	void failed(Claim claim, Long authenticationRevision, Reason reason, Instant retryAt, Instant now);
}
