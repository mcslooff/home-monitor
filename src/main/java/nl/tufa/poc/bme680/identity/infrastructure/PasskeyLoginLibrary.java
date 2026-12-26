package nl.tufa.poc.bme680.identity.infrastructure;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.security.web.webauthn.api.AuthenticatorAssertionResponse;
import org.springframework.security.web.webauthn.api.Bytes;
import org.springframework.security.web.webauthn.api.CredentialRecord;
import org.springframework.security.web.webauthn.api.ImmutablePublicKeyCredentialUserEntity;
import org.springframework.security.web.webauthn.api.PublicKeyCredential;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRequestOptions;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRpEntity;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialUserEntity;
import org.springframework.security.web.webauthn.api.UserVerificationRequirement;
import org.springframework.security.web.webauthn.management.ImmutablePublicKeyCredentialRequestOptionsRequest;
import org.springframework.security.web.webauthn.management.RelyingPartyAuthenticationRequest;
import org.springframework.security.web.webauthn.management.PublicKeyCredentialUserEntityRepository;
import org.springframework.security.web.webauthn.management.UserCredentialRepository;
import org.springframework.security.web.webauthn.management.Webauthn4JRelyingPartyOperations;

import com.webauthn4j.WebAuthnManager;
import com.webauthn4j.data.AuthenticationRequest;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService.VerifiedUsage;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;

/** Invocation-scoped library bridge; never provisions an account or upserts a credential. */
@RequiredArgsConstructor
public final class PasskeyLoginLibrary {
	private final String rpId;
	private final String origin;

	public PublicKeyCredentialRequestOptions options() {
		return operations(null, new AtomicReference<>()).createCredentialRequestOptions(
				new ImmutablePublicKeyCredentialRequestOptionsRequest(null));
	}

	public VerifiedUsage verify(PasskeyCredential current, PublicKeyCredentialRequestOptions options,
			PublicKeyCredential<AuthenticatorAssertionResponse> response) {
		if (!rpId.equals(options.getRpId()) || !UserVerificationRequirement.REQUIRED.equals(options.getUserVerification())
				|| !options.getAllowCredentials().isEmpty()) {
			throw new IllegalArgumentException("Invalid discoverable login policy");
		}
		var updated = new AtomicReference<CredentialRecord>();
		var user = operations(current, updated).authenticate(
				new RelyingPartyAuthenticationRequest(options, response));
		var record = updated.get();
		if (record == null || !new Bytes(current.userHandle().bytes()).equals(user.getId())) {
			throw new IllegalStateException("Missing confirmed library output");
		}
		// Spring 7.2.1 copies the previous backup flags to its updated record. Decode
		// flags with the library ONLY AFTER successful verification of these exact
		// bytes. No second verifier, signature code or independent counter policy.
		var assertion = response.getResponse();
		var metadata = WebAuthnManager.createNonStrictWebAuthnManager().parse(new AuthenticationRequest(
				response.getRawId().getBytes(), assertion.getAuthenticatorData().getBytes(),
				assertion.getClientDataJSON().getBytes(), assertion.getSignature().getBytes())).getAuthenticatorData();
		return new VerifiedUsage(record.getSignatureCount(), metadata.isFlagUV(), metadata.isFlagBS());
	}

	private Webauthn4JRelyingPartyOperations operations(PasskeyCredential current,
			AtomicReference<CredentialRecord> updated) {
		var record = current == null ? null : PasskeyRecordMapper.toLibrary(current);
		var user = current == null ? null : ImmutablePublicKeyCredentialUserEntity.builder()
				.id(new Bytes(current.userHandle().bytes())).name("existing-account").displayName("Home Monitor").build();
		var users = new PublicKeyCredentialUserEntityRepository() {
			@Override
			public PublicKeyCredentialUserEntity findById(Bytes id) {
				return user != null && user.getId().equals(id) ? user : null;
			}

			@Override
			public PublicKeyCredentialUserEntity findByUsername(String username) {
				return null; // Discoverable login never selects accounts by a submitted name.
			}

			@Override
			public void save(PublicKeyCredentialUserEntity entity) {
				throw new UnsupportedOperationException("Login cannot provision accounts");
			}

			@Override
			public void delete(Bytes id) {
				throw new UnsupportedOperationException("Login cannot delete accounts");
			}
		};
		var credentials = new UserCredentialRepository() {
			@Override
			public CredentialRecord findByCredentialId(Bytes id) {
				return record != null && record.getCredentialId().equals(id) ? record : null;
			}

			@Override
			public List<CredentialRecord> findByUserId(Bytes id) {
				return List.of();
			}

			@Override
			public void save(CredentialRecord output) {
				if (record == null || !record.getCredentialId().equals(output.getCredentialId())
						|| !record.getUserEntityUserId().equals(output.getUserEntityUserId())
						|| !updated.compareAndSet(null, output)) {
					throw new IllegalStateException("Unexpected login output");
				}
			}

			@Override
			public void delete(Bytes id) {
				throw new UnsupportedOperationException("Login cannot revoke credentials");
			}
		};
		var operations = new Webauthn4JRelyingPartyOperations(users, credentials,
				PublicKeyCredentialRpEntity.builder().id(rpId).name("Home Monitor").build(), Set.of(origin));
		operations.setCustomizeRequestOptions(builder -> builder.timeout(PasskeyCeremonyStore.LIFETIME)
				.allowCredentials(List.of()).userVerification(UserVerificationRequirement.REQUIRED));
		return operations;
	}
}
