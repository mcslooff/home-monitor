package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.io.IOException;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyException;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.security.BrowserNavigation;

@Controller
@RequiredArgsConstructor
public class PasskeyLoginController {
	private final PasskeyLoginCoordinator login;
	private final PasskeyRegistrationJson json;

	@PostMapping("/webauthn/authenticate/options")
	public void options(HttpServletRequest request, HttpServletResponse response) throws IOException {
		if (BrowserNavigation.signedIn(SecurityContextHolder.getContext().getAuthentication())) {
			throw new IllegalStateException("Use logout before signing in again");
		}
		json.empty(PasskeyRequestFilter.body(request));
		var state = PasskeyLoginState.get(request.getSession(), login);
		response.setContentType("application/json;charset=UTF-8");
		response.getWriter().write(state.begin(BrowserNavigation.loginTarget(request)));
	}

	@PostMapping("/webauthn/authenticate/cancel")
	public void cancel(HttpServletRequest request, HttpServletResponse response) throws IOException {
		PasskeyLoginState.cancelIfPresent(request.getSession(false));
		message(response, 200, "Passkeyaanmelding geannuleerd. Je kunt je wachtwoord gebruiken.");
	}

	@ExceptionHandler(Exception.class)
	public void failure(Exception failure, HttpServletRequest request, HttpServletResponse response) throws IOException {
		PasskeyLoginState.cancelIfPresent(request.getSession(false));
		boolean busy = failure instanceof PasskeyCeremonyException ceremony
				&& ceremony.getReason() == PasskeyCeremonyException.Reason.CAPACITY;
		message(response, busy ? 503 : 400, busy
				? "Passkeyaanmelding is tijdelijk bezet. Probeer later opnieuw of gebruik je wachtwoord."
				: "Passkeyaanmelding kon niet worden gestart. Open de loginpagina opnieuw of gebruik je wachtwoord.");
	}

	private void message(HttpServletResponse response, int status, String text) throws IOException {
		response.setStatus(status);
		response.setHeader("Cache-Control", "no-store");
		response.setContentType("application/json;charset=UTF-8");
		response.getWriter().write(json.message(text));
	}
}
