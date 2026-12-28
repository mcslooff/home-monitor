package nl.tufa.poc.bme680.remeha.domain.port;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaTokens;

public interface RemehaAuthenticator {
	/** One explicitly requested, timed login flow; never retries password submission. */
	RemehaTokens login(String account, String password);

	/** One refresh request. Must never fall back to password authentication. */
	RemehaTokens refresh(String refreshToken);
}
