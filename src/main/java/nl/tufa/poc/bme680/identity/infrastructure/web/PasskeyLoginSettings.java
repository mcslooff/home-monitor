package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.util.Objects;
import java.util.function.BooleanSupplier;

import jakarta.servlet.http.HttpServletRequest;

/** Independent opt-in, with the same fixed RP/origin policy as registration. */
public final class PasskeyLoginSettings {
	private final BooleanSupplier enabled;
	private final PasskeyRegistrationSettings policy;

	public PasskeyLoginSettings(boolean enabled, String origin) {
		this(() -> enabled, origin);
	}

	public PasskeyLoginSettings(BooleanSupplier enabled, String origin) {
		this.enabled = Objects.requireNonNull(enabled);
		this.policy = new PasskeyRegistrationSettings(false, origin);
	}

	public boolean enabled() {
		return enabled.getAsBoolean();
	}

	public String origin() {
		return policy.origin();
	}

	public boolean secure(HttpServletRequest request) {
		return enabled() && policy.trusted(request);
	}

	public boolean permits(HttpServletRequest request) {
		return secure(request) && origin().equals(request.getHeader("Origin"));
	}
}
