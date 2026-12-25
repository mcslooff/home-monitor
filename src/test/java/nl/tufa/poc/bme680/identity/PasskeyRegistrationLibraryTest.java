package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.web.webauthn.api.AttestationConveyancePreference;
import org.springframework.security.web.webauthn.api.ResidentKeyRequirement;
import org.springframework.security.web.webauthn.api.UserVerificationRequirement;

import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationLibrary;
import tools.jackson.databind.json.JsonMapper;

class PasskeyRegistrationLibraryTest {
	private final PasskeyRegistrationLibrary library =
			new PasskeyRegistrationLibrary("pai01.home", "https://pai01.home:8443");
	private final HttpUser user = new HttpUser(7L, "owner", null, true, Set.of(Role.USER), 3);
	private final PasskeyBytes handle = new PasskeyBytes(new byte[32]);
	private final PasskeyRegistrationJson json = new PasskeyRegistrationJson();

	@Test
	void testOptionsUseServerSelectedIdentityAndExplicitRegistrationPolicy() {
		var options = library.options(user, handle, List.of());
		assertEquals("pai01.home", options.getRp().getId());
		assertEquals("Home Monitor", options.getRp().getName());
		assertEquals("owner", options.getUser().getName());
		assertEquals(handle, new PasskeyBytes(options.getUser().getId().getBytes()));
		assertEquals(32, options.getChallenge().getBytes().length);
		assertEquals(PasskeyCeremonyStore.LIFETIME, options.getTimeout());
		assertEquals(ResidentKeyRequirement.REQUIRED, options.getAuthenticatorSelection().getResidentKey());
		assertEquals(UserVerificationRequirement.REQUIRED, options.getAuthenticatorSelection().getUserVerification());
		assertEquals(AttestationConveyancePreference.NONE, options.getAttestation());
		assertFalse(options.getPubKeyCredParams().isEmpty());
		var tree = JsonMapper.builder().build().readTree(json.options(options));
		assertEquals(120000, tree.get("timeout").asLong());
		assertEquals("required", tree.get("authenticatorSelection").get("userVerification").asString());
		assertEquals(handle.base64Url(), tree.get("user").get("id").asString());
	}

	@Test
	void testExistingOwnCredentialsAreExcludedWithoutAutomaticAccountProvisioning() {
		var key = PasskeyCredential.builder().credentialId(new PasskeyBytes(new byte[] {1, 2})).userHandle(handle)
				.publicKey(new PasskeyBytes(new byte[] {3})).attestationObject(new PasskeyBytes(new byte[] {4}))
				.attestationClientDataJson(new PasskeyBytes(new byte[] {5})).transports(Set.of("internal"))
				.label("Existing").uvInitialized(true).createdAt(Instant.parse("2026-12-24T12:00:00Z")).build();
		var options = library.options(user, handle, List.of(key));
		assertEquals(1, options.getExcludeCredentials().size());
		assertEquals(key.credentialId(), new PasskeyBytes(options.getExcludeCredentials().getFirst().getId().getBytes()));
	}

	@Test
	void testIsolatedCodecReadsOnlyBoundedRegistrationFields() {
		String body = """
				{"label":"Key","credential":{"id":"AQI","rawId":"AQI","type":"public-key",
				"response":{"attestationObject":"BA","clientDataJSON":"BQ","transports":["internal"]},
				"clientExtensionResults":{}}}
				""";
		assertEquals(2, json.response(body).getCredential().getRawId().getBytes().length);
		assertThrows(IllegalArgumentException.class, () -> json.response(" ".repeat(PasskeyRegistrationJson.MAX_BODY_BYTES + 1)));
		assertThrows(IllegalArgumentException.class, () -> json.response(body.replace("\"id\":\"AQI\"", "\"id\":\"other\"")));
		assertTrue(json.options(library.options(user, handle, List.of())).length() < PasskeyRegistrationJson.MAX_BODY_BYTES);
	}
}
