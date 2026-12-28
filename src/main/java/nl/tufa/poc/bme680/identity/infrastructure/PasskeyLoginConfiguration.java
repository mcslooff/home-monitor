package nl.tufa.poc.bme680.identity.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.application.PasskeyFeatureService;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyLoginSettings;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRegistrationSettings;

@Configuration(proxyBeanMethods = false)
public class PasskeyLoginConfiguration {
	@Bean
	@DependsOn("passkeyFeatureBootstrap")
	PasskeyLoginSettings passkeyLoginSettings(PasskeyFeatureService features) {
		return new PasskeyLoginSettings(features::loginEnabled, PasskeyRegistrationSettings.CANONICAL_ORIGIN);
	}

	@Bean
	PasskeyLoginCoordinator passkeyLoginCoordinator(PasskeyStorageService storage, PasskeyCeremonyStore<Object> ceremonies,
			PasskeyRegistrationJson json, PasskeyLoginSettings settings, PasskeyFeatureService features) {
		return new PasskeyLoginCoordinator(storage, ceremonies,
				new PasskeyLoginLibrary(PasskeyRegistrationSettings.RP_ID, settings.origin()),
				json, PasskeyRegistrationSettings.RP_ID, settings.origin(), features::current);
	}
}
