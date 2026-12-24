package nl.tufa.poc.bme680.identity.domain.model;

import java.util.Arrays;
import java.util.Base64;

/** Immutable binary value. Deliberately never renders credential material in logs. */
public final class PasskeyBytes {
	private final byte[] value;

	public PasskeyBytes(byte[] value) {
		if (value == null || value.length == 0 || value.length > 32768) {
			throw new IllegalArgumentException("Invalid passkey binary field");
		}
		this.value = value.clone();
	}

	public byte[] bytes() {
		return value.clone();
	}

	public int size() {
		return value.length;
	}

	public String base64Url() {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof PasskeyBytes bytes && Arrays.equals(value, bytes.value);
	}

	@Override
	public int hashCode() {
		return Arrays.hashCode(value);
	}

	@Override
	public String toString() {
		return "[passkey binary field]";
	}
}
