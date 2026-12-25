package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyException;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Purpose;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;

class PasskeyCeremonyStoreTest {
	private final MutableClock clock = new MutableClock();
	private final PasskeyCeremonyStore<String> store = new PasskeyCeremonyStore<>(clock);

	@Test
	void testReplacementAndExactlyOneConsumeForEachSessionKind() {
		var registration = binding(1, Purpose.REGISTRATION, 0);
		var reauthentication = binding(1, Purpose.REAUTHENTICATION, 0);
		store.issue(registration, "old-options", "Phone");
		store.issue(registration, "new-options", "Laptop");
		store.issue(reauthentication, "reauth-options", null);
		assertEquals(2, store.pendingCount());
		var result = store.consume(registration);
		assertEquals("new-options", result.options());
		assertEquals("Laptop", result.label());
		assertFalse(result.toString().contains(result.options()));
		assertThrows(PasskeyCeremonyException.class, () -> store.consume(registration));
		assertEquals("reauth-options", store.consume(reauthentication).options());
		assertEquals(0, store.pendingCount());
	}

	@Test
	void testExpiryAndChangedBindingsConsumeBeforeReturningFailure() {
		var original = binding(1, Purpose.REGISTRATION, 0);
		store.issue(original, "options", "Key");
		assertThrows(PasskeyCeremonyException.class,
				() -> store.consume(binding(1, Purpose.REGISTRATION, 1)));
		assertThrows(PasskeyCeremonyException.class, () -> store.consume(original));
		store.issue(original, "options", "Key");
		clock.advance(119);
		assertEquals("options", store.consume(original).options());
		store.issue(original, "options", "Key");
		clock.advance(120);
		assertThrows(PasskeyCeremonyException.class, () -> store.consume(original));
		store.issue(original, "options", "Key");
		var changedOrigin = new Binding(original.sessionKey(), original.purpose(), original.accountId(),
				original.sessionRevision(), original.userHandle(), original.rpId(), "https://pai01.home:18443");
		assertThrows(PasskeyCeremonyException.class, () -> store.consume(changedOrigin));
		assertThrows(PasskeyCeremonyException.class, () -> store.consume(original));
	}

	@Test
	void testCapacityIsProcessWideExpiredEntriesAreReclaimedAndLogoutClearsBothKinds() {
		for (int index = 0; index < PasskeyCeremonyStore.CAPACITY; index++) {
			store.issue(binding(index, Purpose.REGISTRATION, 0), "options", "Key");
		}
		var failure = assertThrows(PasskeyCeremonyException.class,
				() -> store.issue(binding(257, Purpose.REGISTRATION, 0), "options", "Key"));
		assertEquals(PasskeyCeremonyException.Reason.CAPACITY, failure.getReason());
		// Replacement does not need an additional slot at capacity.
		store.issue(binding(1, Purpose.REGISTRATION, 0), "replacement", "Key");
		assertEquals(PasskeyCeremonyStore.CAPACITY, store.pendingCount());
		clock.advance(120);
		store.issue(binding(257, Purpose.REGISTRATION, 0), "options", "Key");
		assertEquals(1, store.pendingCount());
		store.issue(binding(257, Purpose.REAUTHENTICATION, 0), "options", null);
		store.clearSession(binding(257, Purpose.REGISTRATION, 0).sessionKey());
		assertEquals(0, store.pendingCount());
	}

	@Test
	void testConcurrentNormalCompletionHasExactlyOneConsumer() throws Exception {
		var binding = binding(1, Purpose.REGISTRATION, 0);
		store.issue(binding, "options", "Key");
		var start = new CountDownLatch(1);
		var results = new ArrayList<java.util.concurrent.Future<Boolean>>();
		try (var pool = Executors.newFixedThreadPool(2)) {
			for (int index = 0; index < 2; index++) {
				results.add(pool.submit(() -> {
					assertTrue(start.await(5, TimeUnit.SECONDS));
					try {
						store.consume(binding);
						return true;
					} catch (PasskeyCeremonyException expected) {
						return false;
					}
				}));
			}
			start.countDown();
			int successful = 0;
			for (var result : results) {
				if (result.get(5, TimeUnit.SECONDS)) {
					successful++;
				}
			}
			assertEquals(1, successful);
		}
	}

	private static Binding binding(int session, Purpose purpose, long revision) {
		byte[] key = new byte[32];
		java.nio.ByteBuffer.wrap(key).putInt(session);
		return new Binding(new PasskeyBytes(key), purpose, 7L, revision, new PasskeyBytes(new byte[32]),
				"pai01.home", "https://pai01.home:8443");
	}

	private static final class MutableClock extends Clock {
		private Instant now = Instant.parse("2026-12-24T12:00:00Z");

		void advance(long seconds) {
			now = now.plusSeconds(seconds);
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}
	}
}
