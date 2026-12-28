package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Instant;
import java.util.Objects;

public record RemehaTokens(String accessToken, String refreshToken, Instant expiresAt) {
	public RemehaTokens {
		if (accessToken == null || accessToken.isBlank() || accessToken.length() > 16384
				|| refreshToken == null || refreshToken.isBlank() || refreshToken.length() > 16384) {
			throw new IllegalArgumentException("Invalid Remeha tokens");
		}
		Objects.requireNonNull(expiresAt);
	}

	@Override
	public String toString() {
		return "RemehaTokens[REDACTED]";
	}
}
