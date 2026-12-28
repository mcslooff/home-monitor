package nl.tufa.poc.bme680.remeha.infrastructure.auth;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSecret;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTokens;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSecretVault;

/** JCE AES-256-GCM; no home-grown cryptography or password-derived encryption key. */
public final class FileRemehaSecretVault implements RemehaSecretVault {
	private final Path keyFile;
	private final SecureRandom random = new SecureRandom();
	private final JsonMapper mapper = JsonMapper.builder(JsonFactory.builder().streamReadConstraints(
			StreamReadConstraints.builder().maxNestingDepth(4).maxStringLength(16384).build()).build()).build();

	private record Keys(String active, Map<String, SecretKeySpec> values) { }

	public FileRemehaSecretVault(Path keyFile) {
		this.keyFile = keyFile;
	}

	@Override
	public void checkKey() {
		keys();
	}

	@Override
	public String seal(RemehaSecret secret) {
		byte[] plaintext = null;
		try {
			var keys = keys();
			plaintext = mapper.writeValueAsBytes(Map.of("account", secret.account(), "password", secret.password(),
					"access", secret.tokens().accessToken(), "refresh", secret.tokens().refreshToken(),
					"expires", secret.tokens().expiresAt().toString()));
			byte[] iv = new byte[12];
			random.nextBytes(iv);
			var cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, keys.values().get(keys.active()), new GCMParameterSpec(128, iv));
			cipher.updateAAD(aad(keys.active()));
			byte[] encrypted = cipher.doFinal(plaintext);
			byte[] combined = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
			return "v1:" + keys.active() + ":" + Base64.getEncoder().encodeToString(combined);
		} catch (Exception failure) {
			throw new RemehaAuthFailure(Reason.KEY);
		} finally {
			if (plaintext != null) {
				Arrays.fill(plaintext, (byte) 0);
			}
		}
	}

	@Override
	public RemehaSecret open(String envelope) {
		byte[] plaintext = null;
		try {
			if (envelope == null || envelope.length() > 90000) {
				throw new RemehaAuthFailure(Reason.KEY);
			}
			var parts = envelope.split(":", -1);
			if (parts.length != 3 || !"v1".equals(parts[0])) {
				throw new RemehaAuthFailure(Reason.KEY);
			}
			var key = keys().values().get(parts[1]);
			byte[] combined = Base64.getDecoder().decode(parts[2]);
			if (key == null || combined.length < 28) {
				throw new RemehaAuthFailure(Reason.KEY);
			}
			var cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, combined, 0, 12));
			cipher.updateAAD(aad(parts[1]));
			plaintext = cipher.doFinal(combined, 12, combined.length - 12);
			var root = mapper.readTree(plaintext);
			for (String field : java.util.List.of("account", "password", "access", "refresh", "expires")) {
				if (!root.path(field).isString()) {
					throw new RemehaAuthFailure(Reason.KEY);
				}
			}
			return new RemehaSecret(root.path("account").asString(), root.path("password").asString(),
					new RemehaTokens(root.path("access").asString(), root.path("refresh").asString(),
							Instant.parse(root.path("expires").asString())));
		} catch (Exception failure) {
			throw new RemehaAuthFailure(Reason.KEY);
		} finally {
			if (plaintext != null) {
				Arrays.fill(plaintext, (byte) 0);
			}
		}
	}

	private byte[] aad(String id) {
		return ("home-monitor:remeha-auth:v1:" + id).getBytes(StandardCharsets.UTF_8);
	}

	private Keys keys() {
		try {
			if (keyFile == null) {
				throw new RemehaAuthFailure(Reason.KEY);
			}
			byte[] bytes;
			try (var input = Files.newInputStream(keyFile)) {
				bytes = input.readNBytes(4097);
			}
			if (bytes.length > 4096) {
				throw new RemehaAuthFailure(Reason.KEY);
			}
			var lines = new String(bytes, StandardCharsets.US_ASCII).lines().toList();
			var values = new HashMap<String, SecretKeySpec>();
			String active = null;
			for (String line : lines) {
				if (line.isBlank()) {
					continue;
				}
				var pair = line.split("=", 2);
				if (pair.length != 2 || !pair[0].matches("[A-Za-z0-9_-]{1,32}")) {
					throw new RemehaAuthFailure(Reason.KEY);
				}
				if ("active".equals(pair[0])) {
					if (active != null) {
						throw new RemehaAuthFailure(Reason.KEY);
					}
					active = pair[1];
				} else {
					byte[] key = Base64.getDecoder().decode(pair[1]);
					if (key.length != 32 || values.putIfAbsent(pair[0], new SecretKeySpec(key, "AES")) != null) {
						throw new RemehaAuthFailure(Reason.KEY);
					}
					Arrays.fill(key, (byte) 0);
				}
			}
			if (active == null || !values.containsKey(active)) {
				throw new RemehaAuthFailure(Reason.KEY);
			}
			return new Keys(active, Map.copyOf(values));
		} catch (Exception failure) {
			throw new RemehaAuthFailure(Reason.KEY);
		}
	}
}
