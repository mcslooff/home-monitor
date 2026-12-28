package nl.tufa.poc.bme680.remeha.domain.model;

import java.util.Objects;

public record RemehaSecret(String account, String password, RemehaTokens tokens) {
	public RemehaSecret {
		if (account == null || account.isBlank() || account.length() > 254
				|| password == null || password.isEmpty() || password.length() > 1024) {
			throw new IllegalArgumentException("Invalid Remeha credentials");
		}
		Objects.requireNonNull(tokens);
	}

	@Override
	public String toString() {
		return "RemehaSecret[REDACTED]";
	}
}
