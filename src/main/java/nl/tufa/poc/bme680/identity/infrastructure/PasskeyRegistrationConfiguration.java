package nl.tufa.poc.bme680.identity.infrastructure;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyReauthenticationService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.application.PasskeyFeatureService;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRegistrationSettings;

@Configuration(proxyBeanMethods = false)
public class PasskeyRegistrationConfiguration {
	@Bean
	@DependsOn("passkeyFeatureBootstrap")
	PasskeyRegistrationSettings passkeyRegistrationSettings(PasskeyFeatureService features) {
		return new PasskeyRegistrationSettings(features::registrationEnabled,
				PasskeyRegistrationSettings.CANONICAL_ORIGIN);
	}

	@Bean
	PasskeyReauthenticationService passkeyReauthenticationService(HttpUserRepository users, PasswordVerifier passwords,
			UserAdministrationTransaction transaction) {
		return new PasskeyReauthenticationService(users, passwords, transaction, Clock.systemUTC());
	}

	@Bean
	PasskeyRegistrationJson passkeyRegistrationJson() {
		return new PasskeyRegistrationJson();
	}

	@Bean
	PasskeyCeremonyStore<Object> passkeyCeremonies() {
		return new PasskeyCeremonyStore<>(Clock.systemUTC());
	}

	@Bean
	PasskeyRegistrationCoordinator passkeyRegistrationCoordinator(PasskeyStorageService storage,
			PasskeyRegistrationJson json, PasskeyRegistrationSettings settings, PasskeyCeremonyStore<Object> ceremonies,
			PasskeyFeatureService features) {
		return new PasskeyRegistrationCoordinator(storage,
				ceremonies,
				new PasskeyRegistrationLibrary(PasskeyRegistrationSettings.RP_ID, settings.origin()),
				json, PasskeyRegistrationSettings.RP_ID, settings.origin(), features::current);
	}
}
