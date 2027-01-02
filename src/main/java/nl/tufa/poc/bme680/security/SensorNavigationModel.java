package nl.tufa.poc.bme680.security;

import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.dashboard.application.SensorDirectory;

@ControllerAdvice(basePackages = {"nl.tufa.poc.bme680.identity.infrastructure.web",
		"nl.tufa.poc.bme680.dashboard.infrastructure.web", "nl.tufa.poc.bme680.remeha.infrastructure.web",
		"nl.tufa.poc.bme680.heating.infrastructure.web"})
@RequiredArgsConstructor
@Slf4j
public class SensorNavigationModel {
	private final SensorDirectory sensorDirectory;

	@ModelAttribute("navigationSensors")
	public List<SensorDirectory.Sensor> sensors(Authentication authentication, HttpServletRequest request, Model model) {
		String path = BrowserResponses.path(request);
		boolean contentFragment = BrowserResponses.isFragment(request)
				&& (path.equals("/dashboard") || path.equals("/dashboard/") || path.startsWith("/dashboard/sources/")
						|| path.startsWith("/admin/ui"));
		if (!BrowserNavigation.hasRole(authentication, "USER") || contentFragment
				|| !(path.startsWith("/dashboard") || path.startsWith("/admin/ui") || path.equals("/account/passkeys"))) {
			return List.of();
		}
		try {
			var sensors = sensorDirectory.sensors();
			request.setAttribute("navigationSensors", sensors);
			return sensors;
		} catch (RuntimeException failure) {
			log.warn("Navigation sensor directory unavailable", failure);
			String warning = "Sensorlijst kon niet worden gelezen.";
			request.setAttribute("navigationSensorWarning", warning);
			model.addAttribute("navigationSensorWarning", warning);
			return List.of();
		}
	}
}
