package nl.tufa.poc.bme680.identity.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Purpose;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.security.StoredUserDetails;

/** Mocked policy output only; no assertions, signatures or network authentication attempts. */
class PasskeyLoginFilterTest {
	private static final String ORIGIN = PasskeyRegistrationSettings.CANONICAL_ORIGIN;
	private final PasskeyLoginCoordinator login = mock(PasskeyLoginCoordinator.class);
	private final PasskeyRegistrationJson json = new PasskeyRegistrationJson();
	private final SessionAuthenticationStrategy sessions = mock(SessionAuthenticationStrategy.class);
	private final PasskeyLoginFilter filter = new PasskeyLoginFilter(login, json);
	private final MockHttpSession session = new MockHttpSession();

	@AfterEach
	void clearContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void testLibraryAccountBecomesStoredPrincipalWithOnlyCurrentRolesAndNoPassword() throws Exception {
		filter.setSessionAuthenticationStrategy(sessions);
		filter.setSecurityContextRepository(new HttpSessionSecurityContextRepository());
		var hash = new PasswordHash("{bcrypt}$2a$10$" + "a".repeat(53));
		when(login.finish(any(), any(), any())).thenReturn(
				new HttpUser(7L, "owner", hash, true, Set.of(Role.ADMIN), 9));
		start("/dashboard");
		var request = request();
		var response = new MockHttpServletResponse();
		perform(request, response);
		var authentication = SecurityContextHolder.getContext().getAuthentication();
		var principal = assertInstanceOf(StoredUserDetails.class, authentication.getPrincipal());
		assertEquals(7, principal.getAccountId());
		assertEquals(9, principal.getSessionRevision());
		assertNull(principal.getPassword());
		assertNull(authentication.getCredentials());
		assertEquals(java.util.List.of("ROLE_ADMIN"),
				authentication.getAuthorities().stream().map(Object::toString).toList());
		verify(sessions).onAuthentication(authentication, request, response);
		assertTrue(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY) != null);
		assertNull(PasskeyLoginState.get(session, login).binding());
		assertEquals("{\"redirect\":\"/admin/ui\"}", response.getContentAsString());
	}

	@Test
	void testStorageFailureAndIneligibleBindingNeverCreateAnAuthenticatedSession() throws Exception {
		for (RuntimeException failure : java.util.List.of(new PasskeyStorageException(),
				new DataAccessResourceFailureException("Disposable policy-only outage"))) {
			start("/dashboard");
			doThrow(failure).when(login).finish(any(), any(), any());
			var request = request();
			var response = new MockHttpServletResponse();
			perform(request, response);
			assertEquals(failure instanceof PasskeyStorageException ? 401 : 503, response.getStatus());
			assertNull(SecurityContextHolder.getContext().getAuthentication());
			assertNull(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));
			assertTrue(response.getContentAsString().contains("gebruik je wachtwoord"));
		}
	}

	private void start(String target) {
		doAnswer(invocation -> new PasskeyLoginCoordinator.Start(
				new Binding(invocation.getArgument(0), Purpose.AUTHENTICATION, null, 0, null,
						PasskeyRegistrationSettings.RP_ID, ORIGIN), "{}")).when(login).begin(any());
		PasskeyLoginState.get(session, login).begin(target);
	}

	private MockHttpServletRequest request() {
		var request = new MockHttpServletRequest("POST", "/login/webauthn");
		request.setSession(session);
		request.setSecure(true);
		request.setServerName(PasskeyRegistrationSettings.RP_ID);
		request.setServerPort(8443);
		request.addHeader("Origin", ORIGIN);
		request.setContentType("application/json");
		request.setContent("{}".getBytes(StandardCharsets.UTF_8));
		return request;
	}

	private void perform(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
		new PasskeyRequestFilter(new PasskeyRegistrationSettings(false, ORIGIN), new PasskeyLoginSettings(true, ORIGIN))
				.doFilter(request, response, (input, output) ->
						filter.doFilter(input, output, (ignoredInput, ignoredOutput) -> {
							throw new AssertionError("Login filter must handle completion itself");
						}));
	}
}
