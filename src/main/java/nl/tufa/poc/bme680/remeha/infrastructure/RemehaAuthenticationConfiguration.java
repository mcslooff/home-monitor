package nl.tufa.poc.bme680.remeha.infrastructure;

import java.nio.file.Path;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthenticator;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSecretVault;
import nl.tufa.poc.bme680.remeha.infrastructure.auth.FileRemehaSecretVault;
import nl.tufa.poc.bme680.remeha.infrastructure.auth.RemehaOAuthClient;

@Configuration
public class RemehaAuthenticationConfiguration {
	@Bean
	public RemehaSecretVault remehaSecretVault(@Value("${remeha.key-file:}") String keyFile) {
		return new FileRemehaSecretVault(keyFile.isBlank() ? null : Path.of(keyFile));
	}

	@Bean
	public RemehaAuthenticator remehaAuthenticator() {
		return new RemehaOAuthClient(Clock.systemUTC());
	}

	@Bean
	public RemehaAuthentication remehaAuthentication(RemehaAuthenticator authenticator,
			RemehaSecretVault vault, RemehaAuthStore store) {
		return new RemehaAuthentication(authenticator, vault, store, Clock.systemUTC());
	}
}
