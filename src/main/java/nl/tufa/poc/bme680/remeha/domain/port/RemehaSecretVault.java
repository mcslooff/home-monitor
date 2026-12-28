package nl.tufa.poc.bme680.remeha.domain.port;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSecret;

public interface RemehaSecretVault {
	/** Fail before contacting the provider if no usable encryption key is provisioned. */
	void checkKey();
	String seal(RemehaSecret secret);
	RemehaSecret open(String envelope);
}
