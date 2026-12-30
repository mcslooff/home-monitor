package nl.tufa.poc.bme680.remeha.domain.model;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** URL-safe UI identifier, not a credential or authorization boundary. */
public final class RemehaReadingKey {
	private RemehaReadingKey() { }

	public static String of(String id) {
		require(id);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(id.getBytes(StandardCharsets.UTF_8));
	}

	public static String identity(String key) {
		if (key == null || !key.matches("[A-Za-z0-9_-]{1,684}")) {
			throw new IllegalArgumentException("Invalid Remeha reading selection");
		}
		var id = new String(Base64.getUrlDecoder().decode(key), StandardCharsets.UTF_8);
		require(id);
		if (!of(id).equals(key)) {
			throw new IllegalArgumentException("Invalid Remeha reading selection");
		}
		return id;
	}

	private static void require(String id) {
		if (id == null || id.isBlank() || id.length() > 128 || id.codePoints().anyMatch(Character::isISOControl)) {
			throw new IllegalArgumentException("Invalid Remeha reading selection");
		}
	}
}
