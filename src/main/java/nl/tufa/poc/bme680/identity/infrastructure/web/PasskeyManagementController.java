package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.util.Base64;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyReauthenticationService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationCoordinator;
import nl.tufa.poc.bme680.security.BrowserSessionCookies;
import nl.tufa.poc.bme680.security.StoredUserDetails;

/** Own-account form operations; no JavaScript or authenticator required for password fallback. */
@Controller
@RequestMapping("/account/passkeys")
@RequiredArgsConstructor
public class PasskeyManagementController {
	private final PasskeyStorageService storage;
	private final PasskeyReauthenticationService reauthentication;
	private final PasskeyRegistrationCoordinator registration;
	private final PasskeyRegistrationSettings settings;
	private final AdminFormNonces nonces;

	@PostMapping("/confirm")
	public void confirm(@AuthenticationPrincipal StoredUserDetails actor, @RequestParam String password,
			HttpServletRequest request, HttpServletResponse response) {
		requireTrusted(settings, request);
		var state = state(request);
		state.forgetProof();
		if (actor == null) {
			throw new PasskeyStorageException();
		}
		state.confirm(reauthentication.confirmPassword(actor.getAccountId(), actor.getSessionRevision(), password));
		redirect(request, response, "/account/passkeys");
	}

	@GetMapping("/{id}/{operation:label|revoke}")
	public String edit(@PathVariable String id, @PathVariable String operation,
			@AuthenticationPrincipal StoredUserDetails actor, Model model, HttpServletRequest request) {
		requireTrusted(settings, request);
		var keyId = credentialId(id);
		var access = access(request, actor);
		var key = storage.list(access).stream().filter(value -> value.credentialId().equals(keyId))
				.findFirst().orElseThrow(PasskeyStorageException::new);
		model.addAttribute("key", key);
		model.addAttribute("operation", operation);
		model.addAttribute("nonce", nonces.issue(request.getSession(), binding(operation, id)));
		return "browser/passkey-edit";
	}

	@PostMapping("/{id}/{operation:label|revoke}")
	public void change(@PathVariable String id, @PathVariable String operation,
			@RequestParam String nonce, @RequestParam(defaultValue = "") String label,
			@RequestParam(defaultValue = "false") boolean confirmed,
			@AuthenticationPrincipal StoredUserDetails actor, HttpServletRequest request, HttpServletResponse response) {
		requireTrusted(settings, request);
		var keyId = credentialId(id);
		nonces.consume(request.getSession(), nonce, binding(operation, id));
		if (!confirmed) {
			throw new IllegalArgumentException("Explicit confirmation required");
		}
		var access = access(request, actor);
		if ("label".equals(operation)) {
			storage.rename(access, keyId, label);
			redirect(request, response, "/account/passkeys?result=renamed");
		} else if ("revoke".equals(operation)) {
			storage.revoke(access, keyId);
			logout(request, response);
			redirect(request, response, "/login?accountChanged");
		} else {
			throw new IllegalArgumentException("Unknown passkey operation");
		}
	}

	private PasskeyAccess access(HttpServletRequest request, StoredUserDetails actor) {
		return PasskeyController.proof(state(request), actor);
	}

	private PasskeyBrowserState state(HttpServletRequest request) {
		return PasskeyBrowserState.get(request.getSession(), registration);
	}

	static void requireTrusted(PasskeyRegistrationSettings settings, HttpServletRequest request) {
		if (!settings.trusted(request)
				|| "POST".equals(request.getMethod()) && !settings.origin().equals(request.getHeader("Origin"))) {
			throw new PasskeyStorageException();
		}
	}

	static PasskeyBytes credentialId(String value) {
		if (value == null || !value.matches("[A-Za-z0-9_-]{2,1364}")) {
			throw new IllegalArgumentException("Invalid credential identifier");
		}
		var id = new PasskeyBytes(Base64.getUrlDecoder().decode(value));
		if (id.size() > 1023 || !id.base64Url().equals(value)) {
			throw new IllegalArgumentException("Invalid credential identifier");
		}
		return id;
	}

	private static String binding(String operation, String id) {
		return "passkeys:" + operation + ":" + id;
	}

	static void logout(HttpServletRequest request, HttpServletResponse response) {
		new SecurityContextLogoutHandler().logout(request, response, SecurityContextHolder.getContext().getAuthentication());
		BrowserSessionCookies.expireRoot(request, response);
	}

	static void redirect(HttpServletRequest request, HttpServletResponse response, String path) {
		response.setStatus(303);
		response.setHeader("Location", request.getContextPath() + path);
	}
}
