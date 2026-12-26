package nl.tufa.poc.bme680.identity.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

import lombok.Builder;

/** Public registration material required by the selected WebAuthn library, not a response envelope. */
@Builder(toBuilder = true)
public record PasskeyCredential(PasskeyBytes credentialId, PasskeyBytes userHandle, PasskeyBytes publicKey,
		PasskeyBytes attestationObject, PasskeyBytes attestationClientDataJson, Set<String> transports,
		long signatureCount, boolean uvInitialized, boolean backupEligible, boolean backupState,
		String label, Instant createdAt, Instant lastUsedAt, long version) {
	public static final int MAX_PER_ACCOUNT = 10;
	private static final Set<String> SUPPORTED_TRANSPORTS = Set.of("usb", "nfc", "ble", "smart-card", "hybrid", "internal");

	public PasskeyCredential {
		if (credentialId == null || credentialId.size() > 1023 || userHandle == null || userHandle.size() != 32
				|| publicKey == null || publicKey.size() > 4096 || attestationObject == null
				|| attestationClientDataJson == null || attestationClientDataJson.size() > 8192
				|| signatureCount < 0 || signatureCount > 0xffff_ffffL || version < 0) {
			throw new IllegalArgumentException("Invalid stored passkey fields");
		}
		transports = Set.copyOf(transports);
		if (!SUPPORTED_TRANSPORTS.containsAll(transports)) {
			throw new IllegalArgumentException("Unsupported authenticator transport");
		}
		validateLabel(label);
		Objects.requireNonNull(createdAt, "createdAt");
		if (lastUsedAt != null && lastUsedAt.isBefore(createdAt)) {
			throw new IllegalArgumentException("Passkey use precedes registration");
		}
	}

	public static void validateLabel(String label) {
		if (label == null || label.isBlank() || label.codePointCount(0, label.length()) > 64
				|| label.codePoints().anyMatch(code -> Character.isISOControl(code)
						|| code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE)) {
			throw new IllegalArgumentException("Passkey label must contain 1–64 non-control Unicode codepoints");
		}
	}
}
