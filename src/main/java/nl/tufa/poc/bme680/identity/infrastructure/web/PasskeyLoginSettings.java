package nl.tufa.poc.bme680.identity.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;

/** Independent opt-in, with the same fixed RP/origin policy as registration. */
public record PasskeyLoginSettings(boolean enabled, String origin) {
	public PasskeyLoginSettings {
		new PasskeyRegistrationSettings(enabled, origin);
	}

	public boolean secure(HttpServletRequest request) {
		return new PasskeyRegistrationSettings(enabled, origin).secure(request);
	}

	public boolean permits(HttpServletRequest request) {
		return new PasskeyRegistrationSettings(enabled, origin).permits(request);
	}
}
