package nl.tufa.poc.bme680.identity.application;

import java.time.Instant;

import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;

/**
 * Trusted server-side evidence, not client input. The ceremony layer supplies this
 * only after session and recent password/passkey verification.
 */
public record PasskeyAccess(long accountId, long sessionRevision, Instant verifiedAt,
		PasskeyBytes verifyingCredentialId) {
	// A null verifyingCredentialId means recent password verification.
}
