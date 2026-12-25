package nl.tufa.poc.bme680.identity.application;

import lombok.Getter;

@Getter
public class PasskeyCeremonyException extends RuntimeException {
	private final Reason reason;

	public PasskeyCeremonyException(Reason reason) {
		super("Passkey ceremony is unavailable");
		this.reason = reason;
	}

	public enum Reason {
		INVALID_OR_EXPIRED, CAPACITY
	}
}
