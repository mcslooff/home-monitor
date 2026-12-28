package nl.tufa.poc.bme680.remeha.infrastructure.api;

/** Does not retain parser causes, source values or response bodies. */
public final class InvalidRemehaResponseException extends RuntimeException {
	public InvalidRemehaResponseException() {
		super("Invalid or oversized Remeha API response");
	}
}
