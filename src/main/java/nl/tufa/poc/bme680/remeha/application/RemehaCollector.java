package nl.tufa.poc.bme680.remeha.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Optional;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;

/** One supervised step, not a catch-up queue. All retry scheduling/cooldowns are durable except DB-outage protection. */
public final class RemehaCollector implements AutoCloseable {
	private final RemehaAuthentication authentication;
	private final RemehaDashboardClient client;
	private final RemehaCollectionStore store;
	private final Clock clock;
	private final Duration interval;
	private final boolean available;
	private final Optional<RemehaEnergyIngestion> energy;
	private final AtomicBoolean running = new AtomicBoolean();
	private volatile boolean closed;
	private volatile Instant localRetryAt = Instant.MIN;

	public RemehaCollector(RemehaAuthentication authentication, RemehaDashboardClient client,
			RemehaCollectionStore store, Clock clock, Duration interval, boolean available) {
		this(authentication, client, store, clock, interval, available, null);
	}

	public RemehaCollector(RemehaAuthentication authentication, RemehaDashboardClient client,
			RemehaCollectionStore store, Clock clock, Duration interval, boolean available, RemehaEnergyIngestion energy) {
		if (interval.compareTo(Duration.ofSeconds(60)) < 0 || interval.compareTo(Duration.ofHours(1)) > 0) {
			throw new IllegalArgumentException("Remeha collection interval must be between 60 and 3600 seconds");
		}
		this.authentication = authentication;
		this.client = client;
		this.store = store;
		this.clock = clock;
		this.interval = interval;
		this.available = available;
		this.energy = Optional.ofNullable(energy);
	}

	public boolean available() {
		return available && !closed;
	}

	public RemehaCollectionStore.Status status() {
		return store.status();
	}

	public void runOnce() {
		if (!available() || clock.instant().isBefore(localRetryAt) || !running.compareAndSet(false, true)) {
			return;
		}
		try {
			if (!available()) {
				return;
			}
			var claim = store.claim(clock.instant());
			if (claim.isPresent()) {
				collect(claim.get());
			}
		} catch (RuntimeException failure) {
			// Includes failed status writes/uncertain DB commits. No raw diagnostics, no immediate retry storm.
			localRetryAt = clock.instant().plusSeconds(60);
		} finally {
			running.set(false);
		}
	}

	private void collect(RemehaCollectionStore.Claim claim) {
		Long revision = null;
		try {
			if (!available()) {
				return;
			}
			var access = authentication.access();
			revision = access.revision();
			if (!available() || !store.current(claim, revision, clock.instant())) {
				return;
			}
			// Exactly one dashboard request; never repoll the provider under this snapshot identity.
			var snapshot = new RemehaSnapshot(claim.sourceId(), client.dashboard(access.token(), clock.instant()));
			if (!available()) {
				return;
			}
			RemehaEnergyAttempt attempt = null;
			if (energy.isPresent()) {
				var plan = energy.get().plan(claim.sourceId(), snapshot.dashboard(), clock.instant());
				if (plan.isPresent()) {
					// Disable/revalidation during dashboard/DB work must not authorize an extra energy request.
					if (!available() || !store.current(claim, revision, clock.instant())) {
						return;
					}
					attempt = energy.get().fetch(access.token(), plan.get(), clock.instant());
				}
			}
			if (!available()) {
				return;
			}
			Instant completedAt = clock.instant();
			try {
				persist(claim, revision, snapshot, attempt, completedAt);
			} catch (RemehaSnapshotFailure failure) {
				if (failure.reason() != RemehaSnapshotFailure.Reason.STORAGE || !available()) {
					throw failure;
				}
				// One explicit same-object retry only, including a potentially lost commit acknowledgement.
				persist(claim, revision, snapshot, attempt, completedAt);
			}
		} catch (RemehaAuthFailure failure) {
			if (!available()) {
				return;
			}
			switch (failure.reason()) {
				case DISABLED, STALE, BUSY -> store.deferred(claim, clock.instant());
				case AUTHENTICATION, KEY -> store.failed(claim, null, Reason.AUTHENTICATION, null, clock.instant());
				case REMOTE -> store.failed(claim, null, Reason.REMOTE, failure.retryAt(), clock.instant());
				case TRANSPORT -> store.failed(claim, null, Reason.TRANSPORT, null, clock.instant());
				default -> store.failed(claim, null, Reason.STORAGE, null, clock.instant());
			}
		} catch (RemehaCollectionFailure failure) {
			if (available()) {
				store.failed(claim, revision, failure.reason(), failure.retryAt(), clock.instant());
			}
		} catch (RuntimeException failure) {
			if (available()) {
				store.failed(claim, revision, Reason.STORAGE, null, clock.instant());
			}
		}
	}

	private void persist(RemehaCollectionStore.Claim claim, long revision, RemehaSnapshot snapshot,
			RemehaEnergyAttempt attempt, Instant completedAt) {
		if (attempt == null) {
			store.succeeded(claim, revision, snapshot, completedAt, interval);
		} else {
			store.succeededWithEnergy(claim, revision, snapshot, attempt, completedAt, interval);
		}
	}

	@Override
	public void close() {
		closed = true;
	}
}
