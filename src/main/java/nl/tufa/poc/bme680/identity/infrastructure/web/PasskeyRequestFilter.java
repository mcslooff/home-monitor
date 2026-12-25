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
	private final PasskeyRegistrationSettings settings;

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String path = BrowserResponses.path(request);
		if (!(path.equals("/account/passkeys") || path.startsWith("/account/passkeys/")
				|| path.startsWith("/webauthn/"))) {
			chain.doFilter(request, response);
			return;
		}
		response.setHeader("Cache-Control", "no-store");
		if ("POST".equals(request.getMethod()) && POSTS.contains(path)) {
			if (!settings.enabled()) {
				error(response, 404, "Passkeyregistratie is nog niet ingeschakeld.");
				return;
			}
			if (!settings.permits(request)) {
				PasskeyBrowserState.cancelIfPresent(request.getSession(false));
				error(response, 403, "Gebruik de vertrouwde HTTPS-pagina voor passkeyregistratie.");
				return;
			}
			String type = request.getContentType();
			if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
				PasskeyBrowserState.cancelIfPresent(request.getSession(false));
				error(response, 415, "Open de passkeypagina opnieuw; de registratiegegevens zijn ongeldig.");
				return;
			}
			if (request.getContentLengthLong() > PasskeyRegistrationJson.MAX_BODY_BYTES) {
				PasskeyBrowserState.cancelIfPresent(request.getSession(false));
				error(response, 413, "De registratiegegevens zijn te groot.");
				return;
			}
			byte[] body = request.getInputStream().readNBytes(PasskeyRegistrationJson.MAX_BODY_BYTES + 1);
			if (body.length > PasskeyRegistrationJson.MAX_BODY_BYTES) {
				PasskeyBrowserState.cancelIfPresent(request.getSession(false));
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
	}

	private static void error(HttpServletResponse response, int status, String message) throws IOException {
		response.setStatus(status);
		response.setContentType("application/json;charset=UTF-8");
		// All callers use fixed server text without JSON metacharacters, never client input.
		response.getWriter().write("{\"message\":\"" + message + "\"}");
	}
}
