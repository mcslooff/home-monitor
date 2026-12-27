package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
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
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.identity.application.UserSummary;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.security.StoredUserDetails;

@Controller
@RequestMapping("/admin/ui/users")
@RequiredArgsConstructor
public class UserUiController {
	private static final String ROOT = "/admin/ui/users";
	private final UserAdministrationService users;
	private final AdminFormNonces nonces;

	@ModelAttribute("overview")
	public AccountOverview overview(HttpServletRequest request) {
		return AccountOverview.from(request, AccountOverview.Section.HTTP);
	}

	@ModelAttribute("availableRoles")
	public List<Role> availableRoles() {
		return List.of(Role.USER, Role.ADMIN, Role.SENSOR);
	}

	@GetMapping
	public String list(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String role,
			@RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "") String result,
			Model model, HttpServletRequest request) {
		String search = q.strip().toLowerCase(Locale.ROOT);
		model.addAttribute("accounts", users.list().stream()
				.filter(user -> user.username().toLowerCase(Locale.ROOT).contains(search))
				.filter(user -> role.isEmpty() || user.roles().stream().anyMatch(value -> value.name().equals(role)))
				.filter(user -> status.isEmpty() || (user.enabled() ? "enabled" : "disabled").equals(status))
				.toList());
		model.addAttribute("q", q);
		model.addAttribute("role", role);
		model.addAttribute("status", status);
		model.addAttribute("notice", switch (result) {
			case "created" -> "Het HTTP-account is aangemaakt.";
			case "roles" -> "De rollen zijn bijgewerkt. Een werkelijke wijziging beëindigt bestaande browsersessies.";
			case "enabled" -> "De accountstatus is bijgewerkt.";
			case "password" -> "Het wachtwoord is vervangen. Bestaande browsersessies zijn ongeldig; bestaande passkeys blijven geldig.";
			case "recovered" -> "Volledig credentialherstel is verwerkt: wachtwoord vervangen en alle passkeys ingetrokken. Alle oude browsersessies zijn ongeldig.";
			case "deleted" -> "Het HTTP-account is verwijderd. De naam blijft gereserveerd; meetgeschiedenis en MQTT-accounts zijn behouden.";
			default -> null;
		});
		return view("list", request);
	}

	@GetMapping("/{id}")
	public String detail(@PathVariable long id, @RequestParam(defaultValue = "") String result,
			@AuthenticationPrincipal StoredUserDetails actor, Model model, HttpServletRequest request) {
		account(id, actor, model);
		model.addAttribute("notice", switch (result) {
			case "created" -> "Het HTTP-account is aangemaakt.";
			case "roles" -> "De rollen zijn bijgewerkt. Een werkelijke wijziging beëindigt bestaande browsersessies.";
			case "enabled" -> "De accountstatus is bijgewerkt.";
			case "password" -> "Het wachtwoord is vervangen. Bestaande browsersessies zijn ongeldig; bestaande passkeys blijven geldig.";
			case "recovered" -> "Volledig credentialherstel is verwerkt: wachtwoord vervangen en alle passkeys ingetrokken. Alle oude browsersessies zijn ongeldig.";
			default -> null;
		});
		return view("detail", request);
	}

	@GetMapping("/new")
	public String newAccount(Model model, HttpServletRequest request) {
		model.addAttribute("username", "");
		model.addAttribute("enabled", true);
		model.addAttribute("selectedRoles", Set.of(Role.USER));
		model.addAttribute("errors", Map.of());
		nonce("create", model, request);
		return view("new", request);
	}

	@PostMapping
	public String create(@RequestParam(defaultValue = "") String username,
			@RequestParam(defaultValue = "") String password, @RequestParam(defaultValue = "") String passwordConfirmation,
			@RequestParam(defaultValue = "") String enabled, @RequestParam(defaultValue = "") List<String> roles,
			@RequestParam String nonce, @RequestParam(defaultValue = "false") boolean confirmed,
			Model model, HttpServletRequest request, HttpServletResponse response) {
		nonces.consume(request.getSession(), nonce, binding("create"));
		var errors = new LinkedHashMap<String, String>();
		if (!username.matches("[A-Za-z0-9_.@-]{1,64}")) {
			errors.put("username", "Gebruik 1–64 letters, cijfers of _ . @ -.");
		}
		passwordErrors(password, passwordConfirmation, errors);
		var selected = roles(roles, errors);
		statusErrors(enabled, errors);
		confirmation(confirmed, errors);
		model.addAttribute("username", username);
		model.addAttribute("enabled", "true".equals(enabled));
		model.addAttribute("selectedRoles", selected);
		if (!errors.isEmpty()) {
			return invalid("new", "create", errors, model, request, response);
		}
		try {
			var created = users.create(username, password, "true".equals(enabled), selected);
			return redirect(request, response, ROOT + "/" + created.id() + "?result=created");
		} catch (UserManagementException failure) {
			if (failure.reason() != UserManagementException.Reason.CONFLICT) {
				throw failure;
			}
			errors.put("username", "Deze gebruikersnaam bestaat al of is permanent gereserveerd.");
			response.setStatus(409);
			model.addAttribute("errors", errors);
			nonce("create", model, request);
			return view("new", request);
		}
	}

	@GetMapping("/{id}/{operation:roles|password|enabled|delete}")
	public String edit(@PathVariable long id, @PathVariable String operation,
			@AuthenticationPrincipal StoredUserDetails actor, Model model, HttpServletRequest request) {
		var user = account(id, actor, model);
		model.addAttribute("selectedRoles", user.roles());
		model.addAttribute("enabled", !user.enabled());
		model.addAttribute("errors", Map.of());
		model.addAttribute("operation", operation);
		nonce(operation + ":" + id, model, request);
		return view("edit", request);
	}

	@PostMapping("/{id}/roles")
	public String changeRoles(@PathVariable long id, @RequestParam(defaultValue = "") List<String> roles,
			@RequestParam String nonce, @RequestParam(defaultValue = "false") boolean confirmed,
			@AuthenticationPrincipal StoredUserDetails actor, Model model,
			HttpServletRequest request, HttpServletResponse response) {
		nonces.consume(request.getSession(), nonce, binding("roles:" + id));
		account(id, actor, model);
		var errors = new LinkedHashMap<String, String>();
		var selected = roles(roles, errors);
		confirmation(confirmed, errors);
		model.addAttribute("selectedRoles", selected);
		if (!errors.isEmpty()) {
			return invalidEdit("roles", id, errors, model, request, response);
		}
		users.changeRoles(actor.getAccountId(), id, selected);
		return changed(id, actor, "roles", request, response);
	}

	@PostMapping("/{id}/password")
	public String resetPassword(@PathVariable long id, @RequestParam(defaultValue = "") String password,
			@RequestParam(defaultValue = "") String passwordConfirmation, @RequestParam String nonce,
			@RequestParam(defaultValue = "false") boolean confirmed, @AuthenticationPrincipal StoredUserDetails actor,
			Model model, HttpServletRequest request, HttpServletResponse response) {
		nonces.consume(request.getSession(), nonce, binding("password:" + id));
		account(id, actor, model);
		var errors = new LinkedHashMap<String, String>();
		passwordErrors(password, passwordConfirmation, errors);
		confirmation(confirmed, errors);
		if (!errors.isEmpty()) {
			return invalidEdit("password", id, errors, model, request, response);
		}
		users.resetPassword(id, password);
		return changed(id, actor, "password", request, response);
	}

	@PostMapping("/{id}/enabled")
	public String setEnabled(@PathVariable long id, @RequestParam(defaultValue = "") String enabled,
			@RequestParam String nonce, @RequestParam(defaultValue = "false") boolean confirmed,
			@AuthenticationPrincipal StoredUserDetails actor, Model model,
			HttpServletRequest request, HttpServletResponse response) {
		nonces.consume(request.getSession(), nonce, binding("enabled:" + id));
		account(id, actor, model);
		var errors = new LinkedHashMap<String, String>();
		statusErrors(enabled, errors);
		confirmation(confirmed, errors);
		model.addAttribute("enabled", "true".equals(enabled));
		if (!errors.isEmpty()) {
			return invalidEdit("enabled", id, errors, model, request, response);
		}
		users.setEnabled(actor.getAccountId(), id, "true".equals(enabled));
		return redirect(request, response, ROOT + "/" + id + "?result=enabled");
	}

	@PostMapping("/{id}/delete")
	public String delete(@PathVariable long id, @RequestParam(defaultValue = "") String username,
			@RequestParam String nonce, @RequestParam(defaultValue = "false") boolean confirmed,
			@AuthenticationPrincipal StoredUserDetails actor, Model model,
			HttpServletRequest request, HttpServletResponse response) {
		nonces.consume(request.getSession(), nonce, binding("delete:" + id));
		var user = account(id, actor, model);
		var errors = new LinkedHashMap<String, String>();
		if (!user.username().equals(username)) {
			errors.put("username", "De ingevoerde naam komt niet overeen met dit account.");
		}
		confirmation(confirmed, errors);
		model.addAttribute("confirmationName", username);
		if (!errors.isEmpty()) {
			return invalidEdit("delete", id, errors, model, request, response);
		}
		users.delete(actor.getAccountId(), id);
		return redirect(request, response, ROOT + "?result=deleted");
	}

	private UserSummary account(long id, StoredUserDetails actor, Model model) {
		var user = users.get(id);
		model.addAttribute("account", user);
		model.addAttribute("ownAccount", id == actor.getAccountId());
		model.addAttribute("passkeyAccount", user.roles().contains(Role.USER) || user.roles().contains(Role.ADMIN));
		return user;
	}

	private String invalidEdit(String operation, long id, Map<String, String> errors, Model model,
			HttpServletRequest request, HttpServletResponse response) {
		model.addAttribute("operation", operation);
		return invalid("edit", operation + ":" + id, errors, model, request, response);
	}

	private String invalid(String page, String operation, Map<String, String> errors, Model model,
			HttpServletRequest request, HttpServletResponse response) {
		response.setStatus(400);
		model.addAttribute("errors", errors);
		nonce(operation, model, request);
		return view(page, request);
	}

	private void nonce(String operation, Model model, HttpServletRequest request) {
		model.addAttribute("nonce", nonces.issue(request.getSession(), binding(operation)));
	}

	private static String binding(String operation) {
		return "http-users:" + operation;
	}

	private static Set<Role> roles(List<String> values, Map<String, String> errors) {
		var roles = EnumSet.noneOf(Role.class);
		for (String value : values) {
			try {
				roles.add(Role.valueOf(value));
			} catch (IllegalArgumentException failure) {
				errors.put("roles", "Kies alleen de beschikbare rollen.");
			}
		}
		if (roles.isEmpty()) {
			errors.put("roles", "Kies ten minste één rol.");
		}
		return roles;
	}

	private static void passwordErrors(String password, String repeated, Map<String, String> errors) {
		if (password.isBlank() || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72
				|| password.indexOf('\0') >= 0) {
			errors.put("password", "Gebruik minimaal 12 tekens en maximaal 72 UTF-8-bytes. Sommige tekens gebruiken meerdere bytes.");
		}
		if (!password.equals(repeated)) {
			errors.put("passwordConfirmation", "De twee wachtwoorden komen niet overeen.");
		}
	}

	private static void statusErrors(String enabled, Map<String, String> errors) {
		if (!"true".equals(enabled) && !"false".equals(enabled)) {
			errors.put("enabled", "Kies of het account ingeschakeld of vergrendeld moet zijn.");
		}
	}

	private static void confirmation(boolean confirmed, Map<String, String> errors) {
		if (!confirmed) {
			errors.put("confirmed", "Bevestig de getoonde gegevens en gevolgen.");
		}
	}

	private static String changed(long id, StoredUserDetails actor, String result,
			HttpServletRequest request, HttpServletResponse response) {
		if (id == actor.getAccountId()) {
			new SecurityContextLogoutHandler().logout(request, response, SecurityContextHolder.getContext().getAuthentication());
			return redirect(request, response, "/login?accountChanged" + AccountOverview.from(request, AccountOverview.Section.HTTP).loginNext());
		}
		return redirect(request, response, ROOT + "/" + id + "?result=" + result);
	}

	private static String view(String name, HttpServletRequest request) {
		return "admin/users/" + name + (BrowserResponses.isFragment(request) ? " :: content" : "");
	}

	private static String redirect(HttpServletRequest request, HttpServletResponse response, String path) {
		String location = request.getContextPath() + AccountOverview.from(request, AccountOverview.Section.HTTP).afterSuccess(path);
		if (BrowserResponses.isFragment(request)) {
			response.setHeader("HX-Redirect", location);
		} else {
			response.setStatus(303);
			response.setHeader("Location", location);
		}
		return null;
	}
}
