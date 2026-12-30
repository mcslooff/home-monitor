package nl.tufa.poc.bme680.security;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import jakarta.servlet.FilterChain;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;

class BrowserSessionFilterTest {
	private final HttpUserRepository users = mock(HttpUserRepository.class);
	private final BrowserResponses responses = mock(BrowserResponses.class);
	private final FilterChain chain = mock(FilterChain.class);
	private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/ui");
	private final MockHttpServletResponse response = new MockHttpServletResponse();
	private final PasswordHash hash = new PasswordHash(new WebSecurity().passwordEncoder().encode("test-browser-filter"));

	@AfterEach
	void clearAuthentication() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void testUnavailableStoreDoesNotUseCachedAdministratorRights() throws Exception {
		authenticate(new HttpUser(5L, "admin", hash, true, Set.of(Role.ADMIN)));
		when(users.findById(5L)).thenThrow(new DataAccessResourceFailureException("test failure"));
		new BrowserSessionFilter(users, responses).doFilter(request, response, chain);
		verify(chain, never()).doFilter(request, response);
		verify(responses).error(request, response, 503, "Accountcontrole is tijdelijk niet beschikbaar.");
	}

	@Test
	void testUnavailableStoreDoesNotUseCachedDashboardUserRights() throws Exception {
		request.setRequestURI("/dashboard");
		authenticate(new HttpUser(5L, "reader", hash, true, Set.of(Role.USER)));
		when(users.findById(5L)).thenThrow(new DataAccessResourceFailureException("test failure"));
		new BrowserSessionFilter(users, responses).doFilter(request, response, chain);
		verify(chain, never()).doFilter(request, response);
		verify(responses).error(request, response, 503, "Accountcontrole is tijdelijk niet beschikbaar.");
	}

	@Test
	void testSameNameWithDifferentIdCannotReuseDeletedAccountSession() throws Exception {
		authenticate(new HttpUser(5L, "admin", hash, true, Set.of(Role.ADMIN)));
		var session = (MockHttpSession) request.getSession();
		when(users.findById(5L)).thenReturn(Optional.empty());
		new BrowserSessionFilter(users, responses).doFilter(request, response, chain);
		verify(chain, never()).doFilter(request, response);
		verify(responses).login(request, response, true);
		assertNull(SecurityContextHolder.getContext().getAuthentication());
		assertTrue(session.isInvalid());
	}

	private void authenticate(HttpUser user) {
		var principal = new StoredUserDetails(user);
		principal.eraseCredentials();
		SecurityContextHolder.getContext().setAuthentication(
				UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
	}
}
