package nl.tufa.poc.bme680.identity.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;

/**
 * Process-local, bounded pending ceremonies. No credential/account cache. The
 * web adapter supplies an opaque server-side session key, never client input.
 */
public final class PasskeyCeremonyStore<T> {
	public static final Duration LIFETIME = Duration.ofSeconds(120);
	public static final int CAPACITY = 256;
	private final Clock clock;
	private final Map<Slot, Pending<T>> pending = new HashMap<>();

	public PasskeyCeremonyStore(Clock clock) {
		this.clock = Objects.requireNonNull(clock);
	}

	public synchronized void issue(Binding binding, T options, String label) {
		issue(binding, options, label, 0);
	}

	public synchronized void issue(Binding binding, T options, String label, long configurationRevision) {
		Objects.requireNonNull(binding);
		Objects.requireNonNull(options);
		if (configurationRevision < 0) {
			throw new IllegalArgumentException("Invalid configuration revision");
		}
		if (binding.purpose() == Purpose.REGISTRATION) {
			PasskeyCredential.validateLabel(label);
		}
		Instant now = clock.instant();
		prune(now);
		Slot slot = slot(binding);
		if (!pending.containsKey(slot) && pending.size() >= CAPACITY) {
			throw new PasskeyCeremonyException(PasskeyCeremonyException.Reason.CAPACITY);
		}
		pending.put(slot, new Pending<>(binding, now, now.plus(LIFETIME), options, label, configurationRevision));
	}

	/** Remove atomically before binding/expiry checks and before library verification. */
	public synchronized Pending<T> consume(Binding expected) {
		Objects.requireNonNull(expected);
		Pending<T> ceremony = pending.remove(slot(expected));
		Instant now = clock.instant();
		prune(now);
		if (ceremony == null || !ceremony.binding().equals(expected)
				|| now.isBefore(ceremony.issuedAt()) || !now.isBefore(ceremony.expiresAt())) {
			throw new PasskeyCeremonyException(PasskeyCeremonyException.Reason.INVALID_OR_EXPIRED);
		}
		return ceremony;
	}

	public synchronized void clearSession(PasskeyBytes sessionKey) {
		pending.keySet().removeIf(slot -> slot.sessionKey().equals(sessionKey));
	}

	public synchronized int pendingCount() {
		prune(clock.instant());
		return pending.size();
	}

	private void prune(Instant now) {
		pending.values().removeIf(value -> !now.isBefore(value.expiresAt()) || now.isBefore(value.issuedAt()));
	}

	private static Slot slot(Binding binding) {
		return new Slot(binding.sessionKey(), binding.purpose() == Purpose.REGISTRATION);
	}

	public enum Purpose {
		REGISTRATION, AUTHENTICATION, REAUTHENTICATION
	}

	/**
	 * Account and handle are absent only for discoverable anonymous authentication.
	 * RP/origin are fixed server configuration, not forwarded browser values.
	 */
	public record Binding(PasskeyBytes sessionKey, Purpose purpose, Long accountId, long sessionRevision,
			PasskeyBytes userHandle, String rpId, String origin) {
		public Binding {
			if (sessionKey == null || sessionKey.size() != 32 || purpose == null || sessionRevision < 0
					|| rpId == null || rpId.isBlank() || origin == null || origin.isBlank()) {
				throw new IllegalArgumentException("Invalid ceremony binding");
			}
			if (purpose == Purpose.AUTHENTICATION) {
				if (accountId != null || userHandle != null || sessionRevision != 0) {
					throw new IllegalArgumentException("Discoverable login must not preselect an account");
				}
			} else if (accountId == null || accountId <= 0 || userHandle == null || userHandle.size() != 32) {
				throw new IllegalArgumentException("Own-account ceremony requires an account and handle");
			}
		}
	}

	public record Pending<T>(Binding binding, Instant issuedAt, Instant expiresAt, T options, String label,
			long configurationRevision) {
		@Override
		public String toString() {
			return "[pending passkey ceremony]";
		}
	}

	private record Slot(PasskeyBytes sessionKey, boolean registration) {
	}
}
