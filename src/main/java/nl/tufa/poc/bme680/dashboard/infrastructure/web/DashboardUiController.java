package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.security.Principal;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.ui.Model;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements;
import nl.tufa.poc.bme680.security.BrowserResponses;

@Controller
@RequestMapping("/dashboard")
@RequiredArgsConstructor
public class DashboardUiController {
	private final ReadLiveMeasurements measurements;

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
	public String home(@RequestParam(required = false) String after, Model model, HttpServletRequest request) {
		populate(measurements.sources(after), model);
		model.addAttribute("after", after);
		model.addAttribute("deviceId", null);
		model.addAttribute("refreshPath", request.getContextPath() + "/dashboard" + (after == null ? "" : "?after=" + after));
		return view(request);
	}

	@GetMapping("/sources/{deviceId}")
	public String source(@PathVariable String deviceId, Model model, HttpServletRequest request) {
		populate(measurements.source(deviceId), model);
		model.addAttribute("deviceId", deviceId);
		model.addAttribute("refreshPath", request.getContextPath() + "/dashboard/sources/" + deviceId);
		return view(request);
	}

	private void populate(ReadLiveMeasurements.Page page, Model model) {
		model.addAttribute("readings", page.readings().stream().map(LiveReadingView::from).toList());
		model.addAttribute("nextAfter", page.nextAfter());
		model.addAttribute("calculatedAt", page.calculatedAt().toString());
		model.addAttribute("calculatedLabel", LiveReadingView.time(page.calculatedAt()));
	}

	private String view(HttpServletRequest request) {
		return BrowserResponses.isFragment(request) ? "dashboard/home :: content" : "dashboard/home";
	}

	@GetMapping("/login")
	public String login() {
		return "dashboard/login";
	}
}
