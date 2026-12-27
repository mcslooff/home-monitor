package nl.tufa.poc.bme680.identity.infrastructure.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.CredentialRecoveryService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.security.StoredUserDetails;

@Controller
@RequestMapping("/admin/ui/users/{id}/credential-recovery")
@RequiredArgsConstructor
public class CredentialRecoveryController {
	private final CredentialRecoveryService recovery;
	private final UserAdministrationService users;
	private final AdminFormNonces nonces;
	private final PasskeyRegistrationSettings settings;

	@ModelAttribute("overview")
	public AccountOverview overview(HttpServletRequest request) {
		return AccountOverview.from(request, AccountOverview.Section.HTTP);
	}

	@GetMapping
	public String page(@PathVariable long id, Model model, HttpServletRequest request) {
		PasskeyManagementController.requireTrusted(settings, request);
		var user = users.get(id);
		if (!(user.roles().contains(Role.USER) || user.roles().contains(Role.ADMIN))) {
			throw new PasskeyStorageException();
		}
		model.addAttribute("account", user);
		model.addAttribute("nonce", nonces.issue(request.getSession(), binding(id)));
		return "admin/users/credential-recovery";
	}

	@PostMapping
	public void recover(@PathVariable long id, @RequestParam String nonce, @RequestParam String username,
			@RequestParam String administratorPassword, @RequestParam String password,
			@RequestParam String passwordConfirmation, @RequestParam(defaultValue = "false") boolean confirmed,
			@AuthenticationPrincipal StoredUserDetails actor, HttpServletRequest request, HttpServletResponse response) {
		PasskeyManagementController.requireTrusted(settings, request);
		nonces.consume(request.getSession(), nonce, binding(id));
		if (actor == null) {
			throw new PasskeyStorageException();
		}
		if (!confirmed || !password.equals(passwordConfirmation)) {
			throw new IllegalArgumentException("Confirm the account and replacement password");
		}
		recovery.recover(actor.getAccountId(), actor.getSessionRevision(), administratorPassword, id, username, password);
		var overview = overview(request);
		String path;
		if (id == actor.getAccountId()) {
			PasskeyManagementController.logout(request, response);
			path = "/login?accountChanged" + overview.loginNext();
		} else {
			path = overview.afterSuccess("/admin/ui/users/" + id + "?result=recovered");
		}
		if (BrowserResponses.isFragment(request)) {
			response.setHeader("HX-Redirect", request.getContextPath() + path);
		} else {
			PasskeyManagementController.redirect(request, response, path);
		}
	}

	private static String binding(long id) {
		return "http-users:credential-recovery:" + id;
	}
}
