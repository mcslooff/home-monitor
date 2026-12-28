package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.security.BrowserResponses;

/** Read at most 128 KiB before JSON conversion, including chunked requests. No body tracing. */
@RequiredArgsConstructor
public final class PasskeyRequestFilter extends OncePerRequestFilter {
	private static final String BODY = PasskeyRequestFilter.class.getName() + ".body";
	private static final Set<String> POSTS = Set.of("/account/passkeys/reauthenticate", "/account/passkeys/cancel",
			"/webauthn/register/options", "/webauthn/register");
	private static final Set<String> LOGIN_POSTS = Set.of("/webauthn/authenticate/options",
			"/webauthn/authenticate/cancel", "/login/webauthn");
	private final PasskeyRegistrationSettings settings;
	private final PasskeyLoginSettings login;

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String path = BrowserResponses.path(request);
		boolean management = path.equals("/account/passkeys/confirm")
				|| path.equals("/admin/ui/passkeys")
				|| path.matches("/account/passkeys/[A-Za-z0-9_-]{2,1364}/(label|revoke)")
				|| path.matches("/admin/ui/users/[1-9][0-9]{0,18}/credential-recovery");
		if (!(path.equals("/account/passkeys") || path.startsWith("/account/passkeys/")
				|| path.startsWith("/webauthn/") || path.equals("/login/webauthn") || management)) {
			chain.doFilter(request, response);
			return;
		}
		response.setHeader("Cache-Control", "no-store");
		if (management && "POST".equals(request.getMethod())
				&& !(settings.trusted(request) && settings.origin().equals(request.getHeader("Origin")))) {
			cancel(request);
			error(response, 403, "Gebruik de vertrouwde HTTPS-pagina voor passkeybeheer en herstel.");
			return;
		}
		boolean authenticating = LOGIN_POSTS.contains(path);
		if ("POST".equals(request.getMethod()) && (POSTS.contains(path) || authenticating)) {
			if (!(authenticating ? login.enabled() : settings.enabled())) {
				error(response, 404, "Deze passkeyfunctie is nog niet ingeschakeld.");
				return;
			}
			if (!(authenticating ? login.permits(request) : settings.permits(request))) {
				cancel(request);
				error(response, 403, "Gebruik de vertrouwde HTTPS-pagina voor passkeys.");
				return;
			}
			String type = request.getContentType();
			if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
				cancel(request);
				error(response, 415, "Open de passkeypagina opnieuw; de registratiegegevens zijn ongeldig.");
				return;
			}
			if (request.getContentLengthLong() > PasskeyRegistrationJson.MAX_BODY_BYTES) {
				cancel(request);
				error(response, 413, "De registratiegegevens zijn te groot.");
				return;
			}
			byte[] body = request.getInputStream().readNBytes(PasskeyRegistrationJson.MAX_BODY_BYTES + 1);
			if (body.length > PasskeyRegistrationJson.MAX_BODY_BYTES) {
				cancel(request);
				error(response, 413, "De registratiegegevens zijn te groot.");
				return;
			}
			request.setAttribute(BODY, body);
		}
		chain.doFilter(request, response);
	}

	static String body(HttpServletRequest request) {
		if (!(request.getAttribute(BODY) instanceof byte[] bytes)) {
			throw new IllegalStateException("Bounded passkey request filter is missing");
		}
		try {
			return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
		} catch (java.nio.charset.CharacterCodingException invalid) {
			throw new IllegalArgumentException("Invalid UTF-8 registration body");
		}
	}

	public static void resetSession(jakarta.servlet.http.HttpSession session) {
		PasskeyBrowserState.forgetIfPresent(session);
		PasskeyLoginState.cancelIfPresent(session);
	}

	private static void cancel(HttpServletRequest request) {
		PasskeyBrowserState.cancelIfPresent(request.getSession(false));
		PasskeyLoginState.cancelIfPresent(request.getSession(false));
	}

	private static void error(HttpServletResponse response, int status, String message) throws IOException {
		response.setStatus(status);
		response.setContentType("application/json;charset=UTF-8");
		// All callers use fixed server text without JSON metacharacters, never client input.
		response.getWriter().write("{\"message\":\"" + message + "\"}");
	}
}
