package nl.tufa.poc.bme680.identity.infrastructure.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.PasskeyFeatureService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.security.StoredUserDetails;

@Controller
@RequestMapping("/admin/ui/passkeys")
@RequiredArgsConstructor
public class PasskeyFeatureController {
	private static final String BINDING = "passkey-features";
	private final PasskeyFeatureService features;
	private final PasskeyRegistrationSettings settings;
	private final AdminFormNonces nonces;

	@GetMapping
	public String page(Model model, HttpServletRequest request) {
		PasskeyManagementController.requireTrusted(settings, request);
		model.addAttribute("features", features.current());
		model.addAttribute("nonce", nonces.issue(request.getSession(), BINDING));
		return "admin/passkeys";
	}

	@PostMapping
	public String change(@RequestParam String nonce, @RequestParam long revision,
			@RequestParam(defaultValue = "false") boolean registrationEnabled,
			@RequestParam(defaultValue = "false") boolean loginEnabled, @RequestParam String administratorPassword,
			@AuthenticationPrincipal StoredUserDetails actor, Model model,
			HttpServletRequest request, HttpServletResponse response) {
		PasskeyManagementController.requireTrusted(settings, request);
		nonces.consume(request.getSession(), nonce, BINDING);
		if (actor == null) {
			throw new PasskeyStorageException();
		}
		try {
			features.change(actor.getAccountId(), actor.getSessionRevision(), administratorPassword,
					revision, registrationEnabled, loginEnabled);
		} catch (PasskeyStorageException failure) {
			response.setStatus(400);
			model.addAttribute("error", "Controleer je huidige beheerderswachtwoord en meld je zo nodig opnieuw aan.");
			return page(model, request);
		} catch (UserManagementException failure) {
			response.setStatus(409);
			model.addAttribute("error", "De instellingen zijn inmiddels gewijzigd. Bekijk de actuele stand en probeer opnieuw.");
			return page(model, request);
		}
		PasskeyManagementController.redirect(request, response, "/admin/ui/passkeys?saved");
		return null;
	}
}
