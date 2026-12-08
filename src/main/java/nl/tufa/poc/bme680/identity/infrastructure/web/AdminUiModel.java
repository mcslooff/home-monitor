package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.security.Principal;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(assignableTypes = {AdminUiController.class, MqttUiController.class, UserUiController.class})
public class AdminUiModel {
	@ModelAttribute("adminUsername")
	public String username(Principal principal) {
		return principal == null ? "" : principal.getName();
	}
}
