package nl.tufa.poc.bme680.identity.application;

public class PasskeyStorageException extends RuntimeException {
	public PasskeyStorageException() {
		super("Passkey operation is not available");
	}
}
