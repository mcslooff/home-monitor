package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.security.Principal;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(basePackageClasses = DashboardUiController.class)
public class DashboardUiModel {
	@ModelAttribute("dashboardUsername")
	public String username(Principal principal) {
		return principal == null ? "" : principal.getName();
	}

	@ModelAttribute("canManage")
	public boolean canManage(Authentication authentication) {
		return authentication != null && authentication.getAuthorities().stream()
				.anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
	}
}
