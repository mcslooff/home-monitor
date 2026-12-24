package nl.tufa.poc.bme680.identity.application;

import java.time.Instant;

import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;

public record PasskeySummary(PasskeyBytes credentialId, String label, Instant createdAt, Instant lastUsedAt) {
	public static PasskeySummary from(PasskeyCredential credential) {
		return new PasskeySummary(credential.credentialId(), credential.label(), credential.createdAt(), credential.lastUsedAt());
	}
}
