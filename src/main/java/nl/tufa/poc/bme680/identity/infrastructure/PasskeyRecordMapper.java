package nl.tufa.poc.bme680.identity.infrastructure;

import java.util.stream.Collectors;

import org.springframework.security.web.webauthn.api.AuthenticatorTransport;
import org.springframework.security.web.webauthn.api.Bytes;
import org.springframework.security.web.webauthn.api.CredentialRecord;
import org.springframework.security.web.webauthn.api.ImmutableCredentialRecord;
import org.springframework.security.web.webauthn.api.ImmutablePublicKeyCose;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialType;

import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;

/** Boundary codec only. No verification, username lookup, repository upsert or account provisioning. */
public final class PasskeyRecordMapper {
	private PasskeyRecordMapper() {
	}

	public static PasskeyCredential fromRegistration(CredentialRecord record) {
		if (!PublicKeyCredentialType.PUBLIC_KEY.equals(record.getCredentialType())) {
			throw new IllegalArgumentException("Only public-key credentials can be stored");
		}
		return PasskeyCredential.builder().credentialId(new PasskeyBytes(record.getCredentialId().getBytes()))
				.userHandle(new PasskeyBytes(record.getUserEntityUserId().getBytes()))
				.publicKey(new PasskeyBytes(record.getPublicKey().getBytes()))
				.attestationObject(new PasskeyBytes(record.getAttestationObject().getBytes()))
				.attestationClientDataJson(new PasskeyBytes(record.getAttestationClientDataJSON().getBytes()))
				.transports(record.getTransports().stream().map(AuthenticatorTransport::getValue).collect(Collectors.toSet()))
				.signatureCount(record.getSignatureCount()).uvInitialized(record.isUvInitialized())
				.backupEligible(record.isBackupEligible()).backupState(record.isBackupState())
				.label(record.getLabel()).createdAt(record.getCreated()).build();
	}

	public static CredentialRecord toLibrary(PasskeyCredential credential) {
		return ImmutableCredentialRecord.builder().credentialType(PublicKeyCredentialType.PUBLIC_KEY)
				.credentialId(new Bytes(credential.credentialId().bytes()))
				.userEntityUserId(new Bytes(credential.userHandle().bytes()))
				.publicKey(new ImmutablePublicKeyCose(credential.publicKey().bytes()))
				.attestationObject(new Bytes(credential.attestationObject().bytes()))
				.attestationClientDataJSON(new Bytes(credential.attestationClientDataJson().bytes()))
				.transports(credential.transports().stream().map(AuthenticatorTransport::valueOf).collect(Collectors.toSet()))
				.signatureCount(credential.signatureCount()).uvInitialized(credential.uvInitialized())
				.backupEligible(credential.backupEligible()).backupState(credential.backupState()).label(credential.label())
				.created(credential.createdAt())
				.lastUsed(credential.lastUsedAt() == null ? credential.createdAt() : credential.lastUsedAt()).build();
	}
}
