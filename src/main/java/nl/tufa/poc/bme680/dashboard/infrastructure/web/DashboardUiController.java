package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.security.Principal;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.servlet.http.HttpServletRequest;
import nl.tufa.poc.bme680.security.BrowserResponses;

/** Security/layout foundation only; measurement screens are separate roadmap tasks. */
@Controller
@RequestMapping("/dashboard")
public class DashboardUiController {
	@ModelAttribute("dashboardUsername")
	public String username(Principal principal) {
		return principal == null ? "" : principal.getName();
	}

	@ModelAttribute("canManage")
	public boolean canManage(Authentication authentication) {
		return authentication != null && authentication.getAuthorities().stream()
				.anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
	}

	@GetMapping({"", "/"})
	public String home(HttpServletRequest request) {
		return BrowserResponses.isFragment(request) ? "dashboard/home :: content" : "dashboard/home";
	}

	@GetMapping("/login")
	public String login() {
		return "dashboard/login";
	}
}
