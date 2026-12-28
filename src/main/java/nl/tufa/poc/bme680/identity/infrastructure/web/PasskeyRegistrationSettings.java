package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.net.URI;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import jakarta.servlet.http.HttpServletRequest;

/** Production wiring fixes the canonical origin; the alternate port is only for an isolated test bean. */
public final class PasskeyRegistrationSettings {
	public static final String RP_ID = "pai01.home";
	public static final String CANONICAL_ORIGIN = "https://pai01.home:8443";
	private final BooleanSupplier enabled;
	private final String origin;

	public PasskeyRegistrationSettings(boolean enabled, String origin) {
		this(() -> enabled, origin);
	}

	public PasskeyRegistrationSettings(BooleanSupplier enabled, String origin) {
		var uri = URI.create(origin);
		if (!"https".equals(uri.getScheme()) || !RP_ID.equals(uri.getHost())
				|| uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
				|| !"".equals(uri.getRawPath()) || !(uri.getPort() == 8443 || uri.getPort() == 18443)) {
			throw new IllegalArgumentException("Invalid fixed passkey origin");
		}
		this.enabled = Objects.requireNonNull(enabled);
		this.origin = origin;
	}

	public boolean enabled() {
		return enabled.getAsBoolean();
	}

	public String origin() {
		return origin;
	}

	public boolean secure(HttpServletRequest request) {
		return enabled() && trusted(request);
	}

	/** Management/recovery must remain available when new registration is disabled. */
	public boolean trusted(HttpServletRequest request) {
		var expected = URI.create(origin);
		return request.isSecure() && RP_ID.equalsIgnoreCase(request.getServerName())
				&& expected.getPort() == request.getServerPort();
	}

	public boolean permits(HttpServletRequest request) {
		return secure(request) && origin.equals(request.getHeader("Origin"));
	}
}
