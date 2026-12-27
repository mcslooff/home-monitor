package nl.tufa.poc.bme680.identity.infrastructure;

import java.security.SecureRandom;
import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.application.CredentialRecoveryService;
import nl.tufa.poc.bme680.identity.application.port.PasswordHasher;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;

/** Storage only: no WebAuthn endpoints, filters or automatic account provisioning. */
@Configuration(proxyBeanMethods = false)
public class PasskeyStorageConfiguration {
	@Bean
	CredentialRecoveryService credentialRecoveryService(HttpUserRepository users, PasskeyRepository credentials,
			PasswordHasher passwords, PasswordVerifier verifier, UserAdministrationTransaction transaction) {
		return new CredentialRecoveryService(users, credentials, passwords, verifier, transaction, Clock.systemUTC());
	}

	@Bean
	PasskeyStorageService passkeyStorageService(HttpUserRepository users, PasskeyRepository credentials,
			UserAdministrationTransaction transaction) {
		var random = new SecureRandom();
		return new PasskeyStorageService(users, credentials, transaction, () -> {
			byte[] handle = new byte[32];
			random.nextBytes(handle);
			return new PasskeyBytes(handle);
		}, Clock.systemUTC());
	}
}
