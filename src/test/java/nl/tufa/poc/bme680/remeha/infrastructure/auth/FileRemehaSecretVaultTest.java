package nl.tufa.poc.bme680.remeha.infrastructure.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSecret;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTokens;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;

class FileRemehaSecretVaultTest {
	@TempDir
	Path directory;

	@Test
	void testRoundTripUsesFreshIvAndRedactsAllSecretModels() throws Exception {
		Path file = directory.resolve("keys");
		Files.writeString(file, "active=first\nfirst=" + key(1));
		var vault = new FileRemehaSecretVault(file);
		var secret = secret();
		String first = vault.seal(secret);
		String second = vault.seal(secret);
		assertNotEquals(first, second);
		assertEquals(secret, vault.open(first));
		assertEquals(secret, vault.open(second));
		for (String value : java.util.List.of(secret.account(), secret.password(), secret.tokens().accessToken(),
				secret.tokens().refreshToken())) {
			assertFalse(first.contains(value));
			assertFalse(secret.toString().contains(value));
			assertFalse(secret.tokens().toString().contains(value));
		}
	}

	@Test
	void testRotationReadsOldKeyAndWritesActiveKey() throws Exception {
		Path file = directory.resolve("keys");
		Files.writeString(file, "active=first\nfirst=" + key(1));
		var vault = new FileRemehaSecretVault(file);
		String old = vault.seal(secret());
		Files.writeString(file, "active=second\nfirst=" + key(1) + "\nsecond=" + key(2));
		assertEquals(secret(), vault.open(old));
		String rotated = vault.seal(vault.open(old));
		assertEquals("second", rotated.split(":")[1]);
		Files.writeString(file, "active=second\nsecond=" + key(2));
		assertEquals(secret(), vault.open(rotated));
		assertKeyFailure(() -> vault.open(old));
	}

	@Test
	void testMissingWrongAndInvalidKeysFailSafelyWithoutPlaintextFallback() throws Exception {
		assertKeyFailure(() -> new FileRemehaSecretVault(null).checkKey());
		Path file = directory.resolve("keys");
		assertKeyFailure(() -> new FileRemehaSecretVault(file).checkKey());
		Files.writeString(file, "active=first\nfirst=" + key(1));
		var vault = new FileRemehaSecretVault(file);
		String envelope = vault.seal(secret());
		Files.writeString(file, "active=first\nfirst=" + key(2));
		assertKeyFailure(() -> vault.open(envelope));
		for (String content : java.util.List.of("", "active=missing", "active=first\nfirst=invalid",
				"active=first\nfirst=" + Base64.getEncoder().encodeToString(new byte[16]),
				"active=first\nfirst=" + key(1) + "\nfirst=" + key(1), "x".repeat(4097))) {
			Files.writeString(file, content);
			assertKeyFailure(vault::checkKey);
		}
	}

	private void assertKeyFailure(Runnable action) {
		var failure = assertThrows(RemehaAuthFailure.class, action::run);
		assertEquals(Reason.KEY, failure.reason());
		assertNull(failure.getCause());
	}

	private RemehaSecret secret() {
		return new RemehaSecret("fixture@example.invalid", "fixture-password",
				new RemehaTokens("fixture-access", "fixture-refresh", Instant.parse("2027-01-01T00:00:00Z")));
	}

	private String key(int value) {
		byte[] key = new byte[32];
		java.util.Arrays.fill(key, (byte) value);
		return Base64.getEncoder().encodeToString(key);
	}
}
