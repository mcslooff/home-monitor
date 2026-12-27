package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.io.IOException;
import java.util.List;

import org.springframework.dao.DataAccessException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.TransactionException;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyException;
import nl.tufa.poc.bme680.identity.application.PasskeyReauthenticationService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.application.PasskeySummary;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.security.StoredUserDetails;
import tools.jackson.core.JacksonException;

/** Own-account registration only. No account-ID/username/handle is bound from requests. */
@Controller
@RequiredArgsConstructor
public class PasskeyController {
	private final PasskeyStorageService storage;
	private final PasskeyReauthenticationService reauthentication;
	private final PasskeyRegistrationCoordinator registration;
	private final PasskeyRegistrationJson json;
	private final PasskeyRegistrationSettings settings;
	private final BrowserResponses responses;

	@GetMapping("/account/passkeys")
	public String page(@AuthenticationPrincipal StoredUserDetails actor, Model model,
			HttpServletRequest request) {
		var state = state(request);
		List<PasskeySummary> keys = List.of();
		boolean confirmed = false;
		if (state.access() != null) {
			try {
				var access = proof(state, actor);
				keys = storage.list(access);
				confirmed = true;
			} catch (PasskeyStorageException invalid) {
				state.forgetProof();
			}
		}
		model.addAttribute("passkeys", keys);
		model.addAttribute("confirmed", confirmed);
		model.addAttribute("registrationEnabled", settings.enabled());
		model.addAttribute("registrationSecure", settings.secure(request));
		model.addAttribute("passkeyOrigin", settings.origin());
		model.addAttribute("managementSecure", settings.trusted(request));
		model.addAttribute("managementNotice", "renamed".equals(request.getParameter("result"))
				? "De naam is opgeslagen. Andere credentials en browsersessies blijven geldig." : null);
		return "browser/passkeys";
	}

	@PostMapping("/account/passkeys/reauthenticate")
	public void confirm(@AuthenticationPrincipal StoredUserDetails actor, HttpServletRequest request,
			HttpServletResponse response) throws IOException {
		var state = state(request);
		state.forgetProof();
		requireActor(actor);
		var access = reauthentication.confirmPassword(actor.getAccountId(), actor.getSessionRevision(),
				json.password(PasskeyRequestFilter.body(request)));
		state.confirm(access);
		message(response, 200, "Je identiteit is opnieuw bevestigd. Je kunt nu een eigen passkey toevoegen.");
	}

	@PostMapping("/webauthn/register/options")
	public void options(@AuthenticationPrincipal StoredUserDetails actor, HttpServletRequest request,
			HttpServletResponse response) throws IOException {
		var state = state(request);
		var access = proof(state, actor);
		var start = registration.begin(access, state.sessionKey(), json.label(PasskeyRequestFilter.body(request)));
		state.started(start.binding());
		if (state.access() != access) {
			state.cancel();
			throw new PasskeyStorageException();
		}
		response.setContentType("application/json;charset=UTF-8");
		response.getWriter().write(start.optionsJson());
	}

	@PostMapping("/webauthn/register")
	public void finish(@AuthenticationPrincipal StoredUserDetails actor, HttpServletRequest request,
			HttpServletResponse response) throws IOException {
		var state = state(request);
		var access = proof(state, actor);
		var binding = state.binding();
		if (binding == null) {
			throw new PasskeyCeremonyException(PasskeyCeremonyException.Reason.INVALID_OR_EXPIRED);
		}
		registration.finish(access, binding, PasskeyRequestFilter.body(request), () -> state.current(access, binding));
		state.cancel();
		message(response, 200, "De passkey is opgeslagen. Open het overzicht om de actuele passkeys te bekijken.");
	}

	@PostMapping("/account/passkeys/cancel")
	public void cancel(HttpServletRequest request, HttpServletResponse response) throws IOException {
		state(request).cancel();
		message(response, 200, "De registratie is geannuleerd. Je wachtwoordlogin blijft beschikbaar.");
	}

	@ExceptionHandler(Exception.class)
	public void failure(Exception failure, HttpServletRequest request, HttpServletResponse response) throws IOException {
		PasskeyBrowserState.cancelIfPresent(request.getSession(false));
		int status;
		String text;
		if (failure instanceof PasskeyCeremonyException ceremony) {
			status = ceremony.getReason() == PasskeyCeremonyException.Reason.CAPACITY ? 503 : 409;
			text = status == 503 ? "Passkeyregistratie is tijdelijk bezet. Probeer het later opnieuw."
					: "Dit registratieverzoek is verlopen, gewijzigd of al gebruikt. Start bewust een nieuw verzoek.";
		} else if (failure instanceof PasskeyStorageException) {
			status = 403;
			text = "De bevestiging of accountcontrole is niet geldig. Open het overzicht en bevestig je wachtwoord opnieuw.";
		} else if (failure instanceof DataAccessException || failure instanceof TransactionException) {
			status = 503;
			text = "De opslag is tijdelijk niet beschikbaar. De uitkomst kan onzeker zijn; controleer het overzicht "
					+ "voordat je bewust opnieuw registreert.";
		} else if (failure instanceof IllegalArgumentException || failure instanceof JacksonException) {
			status = 400;
			text = "De registratiegegevens zijn ongeldig. Controleer het label en start bewust een nieuw verzoek.";
		} else {
			status = 503;
			text = "De registratie kon niet worden bevestigd. Controleer het overzicht; herhaal niet automatisch.";
		}
		if ("GET".equals(request.getMethod())) {
			responses.error(request, response, status, text);
		} else {
			message(response, status, text);
		}
	}

	private PasskeyBrowserState state(HttpServletRequest request) {
		return PasskeyBrowserState.get(request.getSession(), registration);
	}

	static PasskeyAccess proof(PasskeyBrowserState state, StoredUserDetails actor) {
		requireActor(actor);
		var proof = state.access();
		if (proof == null || proof.accountId() != actor.getAccountId()
				|| proof.sessionRevision() != actor.getSessionRevision()) {
			state.forgetProof();
			throw new PasskeyStorageException();
		}
		return proof;
	}

	private static void requireActor(StoredUserDetails actor) {
		if (actor == null) {
			throw new PasskeyStorageException();
		}
	}

	private void message(HttpServletResponse response, int status, String text) throws IOException {
		response.setStatus(status);
		response.setHeader("Cache-Control", "no-store");
		response.setContentType("application/json;charset=UTF-8");
		response.getWriter().write(json.message(text));
	}
}
