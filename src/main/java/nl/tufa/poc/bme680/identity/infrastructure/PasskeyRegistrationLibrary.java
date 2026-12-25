package nl.tufa.poc.bme680.identity.infrastructure;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.webauthn.api.AttestationConveyancePreference;
import org.springframework.security.web.webauthn.api.AuthenticatorSelectionCriteria;
import org.springframework.security.web.webauthn.api.Bytes;
import org.springframework.security.web.webauthn.api.CredentialRecord;
import org.springframework.security.web.webauthn.api.ImmutablePublicKeyCredentialUserEntity;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialCreationOptions;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRpEntity;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialUserEntity;
import org.springframework.security.web.webauthn.api.ResidentKeyRequirement;
import org.springframework.security.web.webauthn.api.UserVerificationRequirement;
import org.springframework.security.web.webauthn.management.ImmutablePublicKeyCredentialCreationOptionsRequest;
import org.springframework.security.web.webauthn.management.ImmutableRelyingPartyRegistrationRequest;
import org.springframework.security.web.webauthn.management.PublicKeyCredentialUserEntityRepository;
import org.springframework.security.web.webauthn.management.RelyingPartyPublicKey;
import org.springframework.security.web.webauthn.management.UserCredentialRepository;
import org.springframework.security.web.webauthn.management.Webauthn4JRelyingPartyOperations;

import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;

/**
 * Invocation-scoped library adapters, not general repository beans. Options use
 * only server-selected accounts. Verification captures library output; durable,
 * insert-only storage remains a separate step within the lifecycle transaction.
 */
public final class PasskeyRegistrationLibrary {
	private final String rpId;
	private final String origin;

	public PasskeyRegistrationLibrary(String rpId, String origin) {
		this.rpId = rpId;
		this.origin = origin;
	}

	public PublicKeyCredentialCreationOptions options(HttpUser account, PasskeyBytes handle,
			List<PasskeyCredential> existing) {
		var operations = operations(account, handle, existing, new AtomicReference<>());
		var principal = UsernamePasswordAuthenticationToken.authenticated(account.username(), null, List.of());
		return operations.createPublicKeyCredentialCreationOptions(
				new ImmutablePublicKeyCredentialCreationOptionsRequest(principal));
	}

	public PasskeyCredential verify(HttpUser account, PasskeyBytes handle, List<PasskeyCredential> current,
			PublicKeyCredentialCreationOptions options, RelyingPartyPublicKey response, String label) {
		if (!new Bytes(handle.bytes()).equals(options.getUser().getId()) || !rpId.equals(options.getRp().getId())) {
			throw new IllegalArgumentException("Registration options do not match the selected account");
		}
		var verified = new AtomicReference<CredentialRecord>();
		// Never trust the response's label as a new operation parameter.
		var record = operations(account, handle, current, verified).registerCredential(
				new ImmutableRelyingPartyRegistrationRequest(options,
						new RelyingPartyPublicKey(response.getCredential(), label)));
		if (record != verified.get()) {
			throw new IllegalStateException("Registration did not produce confirmed library output");
		}
		return PasskeyRecordMapper.fromRegistration(record);
	}

	private Webauthn4JRelyingPartyOperations operations(HttpUser account, PasskeyBytes handle,
			List<PasskeyCredential> current, AtomicReference<CredentialRecord> verified) {
		if (current.size() > PasskeyCredential.MAX_PER_ACCOUNT) {
			throw new IllegalArgumentException("Credential snapshot exceeds the account bound");
		}
		var user = ImmutablePublicKeyCredentialUserEntity.builder().id(new Bytes(handle.bytes()))
				.name(account.username()).displayName(account.username()).build();
		var users = new PublicKeyCredentialUserEntityRepository() {
			@Override
			public PublicKeyCredentialUserEntity findById(Bytes id) {
				return user.getId().equals(id) ? user : null;
			}

			@Override
			public PublicKeyCredentialUserEntity findByUsername(String username) {
				return user.getName().equals(username) ? user : null;
			}

			@Override
			public void save(PublicKeyCredentialUserEntity entity) {
				throw new UnsupportedOperationException("Automatic account provisioning is not supported");
			}

			@Override
			public void delete(Bytes id) {
				throw new UnsupportedOperationException("Registration cannot delete accounts");
			}
		};
		var records = current.stream().map(PasskeyRecordMapper::toLibrary).toList();
		var credentials = new UserCredentialRepository() {
			@Override
			public void save(CredentialRecord record) {
				if (!user.getId().equals(record.getUserEntityUserId()) || !verified.compareAndSet(null, record)) {
					throw new IllegalStateException("Unexpected registration output");
				}
			}

			@Override
			public void delete(Bytes id) {
				throw new UnsupportedOperationException("Registration cannot revoke credentials");
			}

			@Override
			public CredentialRecord findByCredentialId(Bytes id) {
				return records.stream().filter(record -> record.getCredentialId().equals(id)).findFirst().orElse(null);
			}

			@Override
			public List<CredentialRecord> findByUserId(Bytes id) {
				return user.getId().equals(id) ? records : List.of();
			}
		};
		var operations = new Webauthn4JRelyingPartyOperations(users, credentials,
				PublicKeyCredentialRpEntity.builder().id(rpId).name("Home Monitor").build(), Set.of(origin));
		operations.setCustomizeCreationOptions(builder -> builder.timeout(PasskeyCeremonyStore.LIFETIME)
				.attestation(AttestationConveyancePreference.NONE)
				.authenticatorSelection(AuthenticatorSelectionCriteria.builder()
						.residentKey(ResidentKeyRequirement.REQUIRED)
						.userVerification(UserVerificationRequirement.REQUIRED).build()));
		return operations;
	}
}
