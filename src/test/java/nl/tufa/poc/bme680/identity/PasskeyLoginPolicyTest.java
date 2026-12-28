package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;

import org.junit.jupiter.api.Test;
import org.springframework.security.web.webauthn.api.UserVerificationRequirement;

import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyException;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Purpose;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginLibrary;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import tools.jackson.databind.json.JsonMapper;

/** Ceremony/envelope policy only, not constructed signatures or cryptographic failure probes. */
class PasskeyLoginPolicyTest {
	private static final String RP = "pai01.home";
	private static final String ORIGIN = "https://pai01.home:8443";
	private final PasskeyLoginLibrary library = new PasskeyLoginLibrary(RP, ORIGIN);
	private final PasskeyRegistrationJson json = new PasskeyRegistrationJson();
	private final PasskeyCeremonyStore<Object> ceremonies = new PasskeyCeremonyStore<>(Clock.systemUTC());
	private final PasskeyStorageService storage = mock(PasskeyStorageService.class);
	private final PasskeyLoginCoordinator login = new PasskeyLoginCoordinator(storage, ceremonies, library, json, RP, ORIGIN,
			() -> new nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures(true, true, 0));
	private final PasskeyBytes session = new PasskeyBytes(new byte[32]);

	@Test
	void testAnonymousOptionsAreDiscoverableVerifiedBoundedAndNotAccountDependent() {
		var first = library.options();
		var second = library.options();
		assertEquals(RP, first.getRpId());
		assertEquals(UserVerificationRequirement.REQUIRED, first.getUserVerification());
		assertTrue(first.getAllowCredentials().isEmpty());
		assertEquals(PasskeyCeremonyStore.LIFETIME, first.getTimeout());
		assertEquals(32, first.getChallenge().getBytes().length);
		assertNotEquals(first.getChallenge(), second.getChallenge());
		var tree = JsonMapper.builder().build().readTree(json.options(first));
		assertEquals("required", tree.get("userVerification").asString());
		assertEquals(120000, tree.get("timeout").asLong());
		assertFalse(tree.has("user"));
	}

	@Test
	void testCompletionConsumesBeforeParsingAndDoesNotTouchStorageOnCancelledSession() {
		var start = login.begin(session);
		assertThrows(PasskeyCeremonyException.class, () -> login.finish(start.binding(), "{}", () -> false));
		assertEquals(0, ceremonies.pendingCount());
		assertThrows(PasskeyCeremonyException.class, () -> login.finish(start.binding(), "{}", () -> true));
		verify(storage, never()).authenticate(any(), any(), any());
	}

	@Test
	void testMalformedEnvelopeConsumesCeremonyAndCannotBeRetried() {
		var start = login.begin(session);
		assertThrows(IllegalArgumentException.class, () -> login.finish(start.binding(), "null", () -> true));
		assertEquals(0, ceremonies.pendingCount());
		assertThrows(PasskeyCeremonyException.class, () -> login.finish(start.binding(), "null", () -> true));
		verify(storage, never()).authenticate(any(), any(), any());
	}

	@Test
	void testRegistrationAndAnonymousLoginShareOneProcessCapacity() {
		for (int index = 0; index < PasskeyCeremonyStore.CAPACITY; index++) {
			byte[] key = new byte[32];
			key[0] = (byte) index;
			var binding = new Binding(new PasskeyBytes(key), Purpose.REGISTRATION, 7L, 0,
					session, RP, ORIGIN);
			ceremonies.issue(binding, new Object(), "Fixture");
		}
		assertThrows(PasskeyCeremonyException.class, () -> login.begin(session));
		assertEquals(PasskeyCeremonyStore.CAPACITY, ceremonies.pendingCount());
	}

	@Test
	void testOptionsRequestRejectsAccountSelectionAndAssertionRequiresBoundedHandle() {
		json.empty("{}");
		assertThrows(IllegalArgumentException.class, () -> json.empty("[]"));
		assertThrows(IllegalArgumentException.class, () -> json.empty("{\"username\":\"someone\"}"));
		assertThrows(IllegalArgumentException.class, () -> json.assertion("null"));
		assertThrows(IllegalArgumentException.class,
				() -> json.assertion(" ".repeat(PasskeyRegistrationJson.MAX_BODY_BYTES + 1)));
	}
}
