package nl.tufa.poc.bme680.identity.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Purpose;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;

/** Boundary policy checks only; no network bypass attempts. */
class PasskeyWebPolicyTest {
	private final PasskeyRegistrationSettings settings =
			new PasskeyRegistrationSettings(true, PasskeyRegistrationSettings.ORIGIN);

	@Test
	void testFixedSecureOriginAndOptInAreRequiredForRegistrationPosts() throws Exception {
		var request = request("/webauthn/register");
		var response = new MockHttpServletResponse();
		var called = new AtomicBoolean();
		new PasskeyRequestFilter(settings).doFilter(request, response, (input, output) -> called.set(true));
		assertTrue(called.get());
		assertEquals("{}", PasskeyRequestFilter.body(request));
		assertEquals("no-store", response.getHeader("Cache-Control"));
		request = request("/webauthn/register");
		request.setSecure(false);
		assertEquals(403, rejected(request, settings));
		request = request("/webauthn/register");
		request.removeHeader("Origin");
		assertEquals(403, rejected(request, settings));
		assertEquals(404, rejected(request("/webauthn/register"),
				new PasskeyRegistrationSettings(false, PasskeyRegistrationSettings.ORIGIN)));
		assertThrows(IllegalArgumentException.class,
				() -> new PasskeyRegistrationSettings(true, "http://pai01.home:8443"));
	}

	@Test
	void testBodyIsBoundedBeforeConversionAndExistingApiIsUnaffected() throws Exception {
		var request = request("/webauthn/register");
		request.setContent(new byte[PasskeyRegistrationJson.MAX_BODY_BYTES + 1]);
		assertEquals(413, rejected(request, settings));
		request = request("/webauthn/register");
		request.setContentType("application/x-www-form-urlencoded");
		assertEquals(415, rejected(request, settings));
		var api = request("/bme680");
		api.setSecure(false);
		var called = new AtomicBoolean();
		new PasskeyRequestFilter(settings).doFilter(api, new MockHttpServletResponse(),
				(input, output) -> called.set(true));
		assertTrue(called.get());
		assertThrows(IllegalStateException.class, () -> PasskeyRequestFilter.body(api));
	}

	@Test
	void testLogoutDestroysEvidenceAndPendingStateAndNormalLoginClearsPriorProof() {
		var registration = mock(PasskeyRegistrationCoordinator.class);
		var session = new MockHttpSession();
		var state = PasskeyBrowserState.get(session, registration);
		assertSame(state, PasskeyBrowserState.get(session, registration));
		var proof = new PasskeyAccess(7, 3, Instant.parse("2026-12-24T12:00:00Z"), null);
		state.confirm(proof);
		var binding = new Binding(state.sessionKey(), Purpose.REGISTRATION, 7L, 3,
				new PasskeyBytes(new byte[32]), "pai01.home", PasskeyRegistrationSettings.ORIGIN);
		state.started(binding);
		assertTrue(state.current(proof, binding));
		PasskeyRequestFilter.resetSession(session);
		assertNull(state.access());
		assertNull(state.binding());
		state.confirm(proof);
		state.started(binding);
		clearInvocations(registration);
		session.invalidate();
		verify(registration).clearSession(state.sessionKey());
		assertNull(state.access());
		assertFalse(state.current(proof, binding));
		assertThrows(PasskeyStorageException.class, () -> state.confirm(proof));
	}

	private static MockHttpServletRequest request(String path) {
		var request = new MockHttpServletRequest("POST", path);
		request.setSecure(true);
		request.setServerName("pai01.home");
		request.setServerPort(8443);
		request.setContentType("application/json");
		request.setContent("{}".getBytes(StandardCharsets.UTF_8));
		request.addHeader("Origin", PasskeyRegistrationSettings.ORIGIN);
		return request;
	}

	private static int rejected(MockHttpServletRequest request, PasskeyRegistrationSettings settings) throws Exception {
		var response = new MockHttpServletResponse();
		new PasskeyRequestFilter(settings).doFilter(request, response,
				(input, output) -> { throw new AssertionError("Rejected policy must not reach the controller"); });
		return response.getStatus();
	}
}
