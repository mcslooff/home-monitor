package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.io.IOException;

import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.AbstractAuthenticationProcessingFilter;
import org.springframework.transaction.TransactionException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.security.BrowserNavigation;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.security.StoredUserDetails;

/** Uses the browser chain's standard fixation/CSRF strategy and context repository. */
public final class PasskeyLoginFilter extends AbstractAuthenticationProcessingFilter {
	private static final String ATTEMPT = PasskeyLoginFilter.class.getName() + ".attempt";
	private static final String FAILURE = "Aanmelden met passkey is niet gelukt. Probeer opnieuw of gebruik je wachtwoord.";
	private final PasskeyLoginCoordinator login;

	public PasskeyLoginFilter(PasskeyLoginCoordinator login, PasskeyRegistrationJson json) {
		super(request -> "POST".equals(request.getMethod())
				&& "/login/webauthn".equals(BrowserResponses.path(request)));
		this.login = login;
		setAuthenticationSuccessHandler((request, response, authentication) -> {
			var attempt = (Attempt) request.getAttribute(ATTEMPT);
			String destination = request.getContextPath() + BrowserNavigation.landing(authentication, attempt.target());
			PasskeyRequestFilter.resetSession(request.getSession(false));
			response.setHeader("Cache-Control", "no-store");
			response.setContentType("application/json;charset=UTF-8");
			response.getWriter().write(json.redirect(destination));
		});
		setAuthenticationFailureHandler((request, response, failure) -> {
			PasskeyLoginState.cancelIfPresent(request.getSession(false));
			response.setStatus(failure instanceof InternalAuthenticationServiceException ? 503 : 401);
			response.setHeader("Cache-Control", "no-store");
			response.setContentType("application/json;charset=UTF-8");
			response.getWriter().write(json.message(FAILURE));
		});
	}

	@Override
	public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response) {
		try {
			if (BrowserNavigation.signedIn(SecurityContextHolder.getContext().getAuthentication())) {
				throw new BadCredentialsException(FAILURE);
			}
			var state = PasskeyLoginState.get(request.getSession(), login);
			var binding = state.binding();
			if (binding == null) {
				throw new BadCredentialsException(FAILURE);
			}
			var attempt = new Attempt(state, binding, state.target());
			request.setAttribute(ATTEMPT, attempt);
			var user = login.finish(binding, PasskeyRequestFilter.body(request), () -> state.current(binding));
			var principal = new StoredUserDetails(user);
			principal.eraseCredentials();
			return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
		} catch (DataAccessException | TransactionException unavailable) {
			throw new InternalAuthenticationServiceException(FAILURE);
		} catch (RuntimeException invalid) {
			// Do not retain library messages, assertion bytes or account lookup details.
			throw new BadCredentialsException(FAILURE);
		}
	}

	@Override
	protected void successfulAuthentication(HttpServletRequest request, HttpServletResponse response,
			FilterChain chain, Authentication authentication) throws IOException, ServletException {
		var attempt = (Attempt) request.getAttribute(ATTEMPT);
		synchronized (attempt.state()) {
			if (!attempt.state().current(attempt.binding())) {
				throw new BadCredentialsException(FAILURE);
			}
			super.successfulAuthentication(request, response, chain, authentication);
		}
	}

	private record Attempt(PasskeyLoginState state, Binding binding, String target) {
		@Override
		public String toString() {
			return "[passkey login attempt]";
		}
	}
}
