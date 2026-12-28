package nl.tufa.poc.bme680.identity.domain.model;

/** Global feature availability, not credential validity or an authentication grant. */
public record PasskeyFeatures(boolean registrationEnabled, boolean loginEnabled, long revision) {
	public PasskeyFeatures {
		if (revision < 0) {
			throw new IllegalArgumentException("Invalid feature revision");
		}
	}
}
