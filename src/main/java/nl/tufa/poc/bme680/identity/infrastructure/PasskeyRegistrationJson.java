package nl.tufa.poc.bme680.identity.infrastructure;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import org.springframework.security.web.webauthn.api.AuthenticatorTransport;
import org.springframework.security.web.webauthn.api.AuthenticatorAssertionResponse;
import org.springframework.security.web.webauthn.api.Bytes;
import org.springframework.security.web.webauthn.api.PublicKeyCredential;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialCreationOptions;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRequestOptions;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialType;
import org.springframework.security.web.webauthn.jackson.WebauthnJacksonModule;
import org.springframework.security.web.webauthn.management.RelyingPartyPublicKey;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Isolated codec: does not change the existing Basic/JSON or application mapper. */
public final class PasskeyRegistrationJson {
	public static final int MAX_BODY_BYTES = 128 * 1024;
	private final JsonMapper json = JsonMapper.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(16).maxStringLength(65536).build())
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
			.addModule(new WebauthnJacksonModule())
			.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
			.build();

	public String options(PublicKeyCredentialCreationOptions options) {
		return json.writeValueAsString(options);
	}

	public String options(PublicKeyCredentialRequestOptions options) {
		return json.writeValueAsString(options);
	}

	public String redirect(String destination) {
		return json.writeValueAsString(java.util.Map.of("redirect", destination));
	}

	public void empty(String body) {
		var value = json.readTree(body);
		if (value == null || !value.isObject() || !value.isEmpty()) {
			throw new IllegalArgumentException("Expected an empty options request");
		}
	}

	public PublicKeyCredential<AuthenticatorAssertionResponse> assertion(String body) {
		if (body == null || body.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
			throw new IllegalArgumentException("Assertion exceeds the body bound");
		}
		var credential = json.readValue(body, new tools.jackson.core.type.TypeReference<
				PublicKeyCredential<AuthenticatorAssertionResponse>>() { });
		if (credential == null || !PublicKeyCredentialType.PUBLIC_KEY.equals(credential.getType())
				|| !bounded(credential.getRawId(), 1, 1023)
				|| !credential.getRawId().toBase64UrlString().equals(credential.getId())) {
			throw new IllegalArgumentException("Invalid assertion envelope");
		}
		var assertion = credential.getResponse();
		if (assertion == null || !bounded(assertion.getUserHandle(), 32, 32)
				|| !bounded(assertion.getClientDataJSON(), 1, 8192)
				|| !bounded(assertion.getAuthenticatorData(), 37, 32768)
				|| !bounded(assertion.getSignature(), 1, 8192)) {
			throw new IllegalArgumentException("Invalid assertion fields");
		}
		return credential;
	}

	private static boolean bounded(Bytes value, int minimum, int maximum) {
		return value != null && value.getBytes().length >= minimum && value.getBytes().length <= maximum;
	}

	public String label(String body) {
		var parsed = json.readValue(body, Label.class);
		if (parsed == null) {
			throw new IllegalArgumentException("Missing registration label");
		}
		return parsed.label();
	}

	public String password(String body) {
		var parsed = json.readValue(body, Password.class);
		if (parsed == null) {
			throw new IllegalArgumentException("Missing password confirmation");
		}
		return parsed.password();
	}

	public String message(String text) {
		return json.writeValueAsString(java.util.Map.of("message", text));
	}

	public record Label(String label) {
	}

	public record Password(String password) {
		@Override
		public String toString() {
			return "[password confirmation]";
		}
	}

	/** Called only after atomically consuming pending state; envelope is never persisted. */
	public RelyingPartyPublicKey response(String body) {
		if (body == null || body.length() > MAX_BODY_BYTES
				|| body.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
			throw new IllegalArgumentException("Registration response exceeds the body bound");
		}
		var response = json.readValue(body, RelyingPartyPublicKey.class);
		if (response == null) {
			throw new IllegalArgumentException("Missing registration response");
		}
		var credential = response.getCredential();
		if (credential == null || !PublicKeyCredentialType.PUBLIC_KEY.equals(credential.getType())
				|| credential.getRawId() == null || credential.getRawId().getBytes().length == 0
				|| credential.getRawId().getBytes().length > 1023
				|| !credential.getRawId().toBase64UrlString().equals(credential.getId())) {
			throw new IllegalArgumentException("Invalid registration credential envelope");
		}
		var attestation = credential.getResponse();
		if (attestation == null || attestation.getClientDataJSON() == null
				|| attestation.getClientDataJSON().getBytes().length == 0
				|| attestation.getClientDataJSON().getBytes().length > 8192
				|| attestation.getAttestationObject() == null || attestation.getAttestationObject().getBytes().length == 0
				|| attestation.getAttestationObject().getBytes().length > 32768
				|| attestation.getTransports() == null || attestation.getTransports().size() > 6) {
			throw new IllegalArgumentException("Invalid registration response fields");
		}
		Set<AuthenticatorTransport> allowed = Set.of(AuthenticatorTransport.values());
		if (!allowed.containsAll(attestation.getTransports())) {
			throw new IllegalArgumentException("Unsupported registration transport");
		}
		return response;
	}
}
