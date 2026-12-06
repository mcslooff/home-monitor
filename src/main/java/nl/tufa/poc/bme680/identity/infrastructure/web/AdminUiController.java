package nl.tufa.poc.bme680.identity.infrastructure.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.servlet.http.HttpServletRequest;
import nl.tufa.poc.bme680.security.BrowserResponses;

@Controller
@RequestMapping("/admin/ui")
public class AdminUiController {
	@GetMapping({"", "/"})
	public String home(HttpServletRequest request) {
		return BrowserResponses.isFragment(request) ? "admin/home :: content" : "admin/home";
	}

	@GetMapping("/login")
	public String login() {
		return "admin/login";
	}
}
