package nl.tufa.poc.bme680.remeha.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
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
	private final AtomicBoolean running = new AtomicBoolean();
	private volatile boolean closed;
	private volatile Instant localRetryAt = Instant.MIN;

	public RemehaCollector(RemehaAuthentication authentication, RemehaDashboardClient client,
			RemehaCollectionStore store, Clock clock, Duration interval, boolean available) {
		if (interval.compareTo(Duration.ofSeconds(60)) < 0 || interval.compareTo(Duration.ofHours(1)) > 0) {
			throw new IllegalArgumentException("Remeha collection interval must be between 60 and 3600 seconds");
		}
		this.authentication = authentication;
		this.client = client;
		this.store = store;
		this.clock = clock;
		this.interval = interval;
		this.available = available;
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
			Instant completedAt = clock.instant();
			try {
				store.succeeded(claim, revision, snapshot, completedAt, interval);
			} catch (RemehaSnapshotFailure failure) {
				if (failure.reason() != RemehaSnapshotFailure.Reason.STORAGE || !available()) {
					throw failure;
				}
				// One explicit same-object retry only, including a potentially lost commit acknowledgement.
				store.succeeded(claim, revision, snapshot, completedAt, interval);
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

	@Override
	public void close() {
		closed = true;
	}
}
