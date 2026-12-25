package nl.tufa.poc.bme680.security;

import java.security.Principal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import jakarta.servlet.http.HttpServletRequest;

@ControllerAdvice(basePackages = {"nl.tufa.poc.bme680.security",
		"nl.tufa.poc.bme680.identity.infrastructure.web", "nl.tufa.poc.bme680.dashboard.infrastructure.web"})
public class BrowserUiModel {
	@Value("${passkeys.registration.enabled:false}")
	private boolean passkeyRegistrationEnabled;

	@ModelAttribute("passkeyRegistrationEnabled")
	public boolean passkeys() {
		return passkeyRegistrationEnabled;
	}

	@ModelAttribute("browserUsername")
	public String username(Principal principal) {
		return principal == null ? "" : principal.getName();
	}

	@ModelAttribute("canManage")
	public boolean canManage(Authentication authentication) {
		return BrowserNavigation.hasRole(authentication, "ADMIN");
	}

	@ModelAttribute("canViewDashboard")
	public boolean canViewDashboard(Authentication authentication) {
		return BrowserNavigation.hasRole(authentication, "USER");
	}

	@ModelAttribute("browserHome")
	public String home(Authentication authentication) {
		return BrowserNavigation.landing(authentication, "");
	}

	@ModelAttribute("browserPath")
	public String path(HttpServletRequest request) {
		return BrowserResponses.path(request).replaceFirst("/$", "");
	}

	@ModelAttribute("browserSection")
	public String section(HttpServletRequest request) {
		String path = BrowserResponses.path(request);
		if (path.equals("/account/passkeys")) {
			return "account";
		}
		return path.startsWith("/admin/ui") ? "admin" : path.startsWith("/dashboard/weather") ? "weather" : "dashboard";
	}
}
