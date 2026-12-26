package nl.tufa.poc.bme680.identity.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyException;
import nl.tufa.poc.bme680.identity.application.PasskeyReauthenticationService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.security.StoredUserDetails;

/** Direct controller policy tests: no network bypass attempts or cryptographic operations. */
class PasskeyControllerPolicyTest {
	private final PasskeyRegistrationCoordinator registration = mock(PasskeyRegistrationCoordinator.class);
	private final PasskeyStorageService storage = mock(PasskeyStorageService.class);
	private final PasskeyRegistrationJson json = new PasskeyRegistrationJson();
	private final BrowserResponses responses = mock(BrowserResponses.class);
	private final PasskeyController controller = new PasskeyController(storage,
			mock(PasskeyReauthenticationService.class), registration, json,
			new PasskeyRegistrationSettings(false, PasskeyRegistrationSettings.CANONICAL_ORIGIN),
			responses);

	@Test
	void testRegistrationFailuresAreClassifiedAndDoNotDiscloseExceptionDetails() throws Exception {
		var failures = List.of(
				new Failure(new PasskeyCeremonyException(PasskeyCeremonyException.Reason.CAPACITY), 503),
				new Failure(new PasskeyCeremonyException(PasskeyCeremonyException.Reason.INVALID_OR_EXPIRED), 409),
				new Failure(new PasskeyStorageException(), 403),
				new Failure(new DataAccessResourceFailureException("private-fixture-detail"), 503),
				new Failure(new CannotCreateTransactionException("private-fixture-detail"), 503),
				new Failure(new IllegalArgumentException("private-fixture-detail"), 400),
				new Failure(new IllegalStateException("private-fixture-detail"), 503));
		for (var failure : failures) {
			var request = new MockHttpServletRequest("POST", "/webauthn/register");
			var state = PasskeyBrowserState.get(request.getSession(), registration);
			var response = new MockHttpServletResponse();
			controller.failure(failure.exception(), request, response);
			assertEquals(failure.status(), response.getStatus());
			assertEquals("no-store", response.getHeader("Cache-Control"));
			assertFalse(response.getContentAsString().contains("private-fixture-detail"));
			assertNull(state.binding());
		}
	}

	@Test
	void testPageProofChecksClearStaleEvidenceAndKeepUnconfirmedPageUsable() throws Exception {
		var request = new MockHttpServletRequest("GET", "/account/passkeys");
		var actor = mock(StoredUserDetails.class);
		when(actor.getAccountId()).thenReturn(7L);
		when(actor.getSessionRevision()).thenReturn(3L);
		var model = new ExtendedModelMap();
		assertEquals("browser/passkeys", controller.page(actor, model, request));
		assertEquals(false, model.get("confirmed"));
		var state = PasskeyBrowserState.get(request.getSession(), registration);
		for (var proof : List.of(
				new PasskeyAccess(8, 3, Instant.now(), null),
				new PasskeyAccess(7, 4, Instant.now(), null))) {
			state.confirm(proof);
			controller.page(actor, model, request);
			assertEquals(false, model.get("confirmed"));
			assertNull(state.access());
		}
		var proof = new PasskeyAccess(7, 3, Instant.now(), null);
		state.confirm(proof);
		when(storage.list(proof)).thenReturn(List.of());
		controller.page(actor, model, request);
		assertEquals(true, model.get("confirmed"));
		assertThrows(PasskeyCeremonyException.class,
				() -> controller.finish(actor, request, new MockHttpServletResponse()));
		state.forgetProof();
		assertThrows(PasskeyStorageException.class,
				() -> controller.options(actor, request, new MockHttpServletResponse()));
		assertThrows(PasskeyStorageException.class,
				() -> controller.confirm(null, request, new MockHttpServletResponse()));
		controller.cancel(request, new MockHttpServletResponse());
	}

	@Test
	void testLoginFailureAndCancellationAreGenericAndNeverCreateAnAnonymousSession() throws Exception {
		var login = mock(PasskeyLoginCoordinator.class);
		var controller = new PasskeyLoginController(login, json);
		SecurityContextHolder.clearContext();
		for (var failure : List.of(
				new Failure(new PasskeyCeremonyException(PasskeyCeremonyException.Reason.CAPACITY), 503),
				new Failure(new PasskeyCeremonyException(PasskeyCeremonyException.Reason.INVALID_OR_EXPIRED), 400),
				new Failure(new IllegalArgumentException("private-fixture-detail"), 400))) {
			var request = new MockHttpServletRequest("POST", "/webauthn/authenticate/options");
			var response = new MockHttpServletResponse();
			controller.failure(failure.exception(), request, response);
			assertEquals(failure.status(), response.getStatus());
			assertEquals("no-store", response.getHeader("Cache-Control"));
			assertFalse(response.getContentAsString().contains("private-fixture-detail"));
			assertNull(request.getSession(false));
			response = new MockHttpServletResponse();
			controller.cancel(request, response);
			assertEquals(200, response.getStatus());
			assertNull(request.getSession(false));
		}
	}

	@Test
	void testGetFailureUsesHtmlResponseAndClearsPendingRegistration() throws Exception {
		var request = new MockHttpServletRequest("GET", "/account/passkeys");
		var state = PasskeyBrowserState.get(request.getSession(), registration);
		var response = new MockHttpServletResponse();
		controller.failure(new PasskeyStorageException(), request, response);
		assertNull(state.binding());
		verify(responses).error(request, response, 403,
				"De bevestiging of accountcontrole is niet geldig. Open het overzicht en bevestig je wachtwoord opnieuw.");
	}

	@Test
	void testSignedInLoginOptionsRequireLogoutAndFailureClearsExistingState() throws Exception {
		var login = mock(PasskeyLoginCoordinator.class);
		var controller = new PasskeyLoginController(login, json);
		var request = new MockHttpServletRequest("POST", "/webauthn/authenticate/options");
		var state = PasskeyLoginState.get(request.getSession(), login);
		try {
			SecurityContextHolder.getContext().setAuthentication(
					UsernamePasswordAuthenticationToken.authenticated("fixture", null, List.of()));
			assertThrows(IllegalStateException.class,
					() -> controller.options(request, new MockHttpServletResponse()));
			controller.failure(new IllegalStateException("private-fixture-detail"), request, new MockHttpServletResponse());
			assertNull(state.binding());
			assertEquals("", state.target());
		} finally {
			SecurityContextHolder.clearContext();
		}
	}

	private record Failure(Exception exception, int status) { }
}
