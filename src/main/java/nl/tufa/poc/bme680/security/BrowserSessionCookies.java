package nl.tufa.poc.bme680.security;

import java.io.IOException;

import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Retire the old path-scoped cookie without expiring the new shared root cookie. */
public final class BrowserSessionCookies extends OncePerRequestFilter {
	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		// Always send the expiry: dashboard requests do not carry the old /admin/ui cookie.
		expire(request, response, request.getContextPath() + "/admin/ui");
		chain.doFilter(request, response);
	}

	public static void expireRoot(HttpServletRequest request, HttpServletResponse response) {
		String configured = request.getServletContext().getSessionCookieConfig().getPath();
		expire(request, response, configured == null ? "/" : configured);
	}

	private static void expire(HttpServletRequest request, HttpServletResponse response, String path) {
		var cookie = new Cookie("JSESSIONID", "");
		cookie.setPath(path);
		cookie.setMaxAge(0);
		cookie.setHttpOnly(true);
		cookie.setSecure(request.isSecure() || request.getServletContext().getSessionCookieConfig().isSecure());
		cookie.setAttribute("SameSite", "Lax");
		response.addCookie(cookie);
	}
}
