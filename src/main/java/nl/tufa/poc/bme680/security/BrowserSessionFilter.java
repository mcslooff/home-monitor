package nl.tufa.poc.bme680.security;

import java.io.IOException;
import java.util.stream.Collectors;

import org.springframework.dao.DataAccessException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;

/** Recheck persistent identity, status, roles and revision on every browser request. */
@RequiredArgsConstructor
final class BrowserSessionFilter extends OncePerRequestFilter {
	private final HttpUserRepository users;
	private final BrowserResponses responses;

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		var authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.isAuthenticated()
				&& authentication.getPrincipal() instanceof StoredUserDetails principal) {
			boolean valid;
			try {
				valid = users.findById(principal.getAccountId()).filter(user -> user.enabled()
						&& user.username().equals(principal.getUsername())
						&& user.sessionRevision() == principal.getSessionRevision()
						&& user.roles().stream().map(role -> "ROLE_" + role.name()).collect(Collectors.toSet())
								.equals(principal.getAuthorities().stream()
										.map(authority -> authority.getAuthority()).collect(Collectors.toSet())))
						.isPresent();
			} catch (DataAccessException | TransactionException failure) {
				responses.error(request, response, 503, "Accountcontrole is tijdelijk niet beschikbaar.");
				return;
			}
			if (!valid) {
				var session = request.getSession(false);
				if (session != null) {
					session.invalidate();
				}
				SecurityContextHolder.clearContext();
				responses.login(request, response, true);
				return;
			}
		}
		chain.doFilter(request, response);
	}
}
