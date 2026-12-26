package nl.tufa.poc.bme680.identity.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyLoginSettings;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRegistrationSettings;

@Configuration(proxyBeanMethods = false)
public class PasskeyLoginConfiguration {
	@Bean
	PasskeyLoginSettings passkeyLoginSettings(@Value("${passkeys.login.enabled:false}") boolean enabled) {
		return new PasskeyLoginSettings(enabled, PasskeyRegistrationSettings.CANONICAL_ORIGIN);
	}

	@Bean
	PasskeyLoginCoordinator passkeyLoginCoordinator(PasskeyStorageService storage, PasskeyCeremonyStore<Object> ceremonies,
			PasskeyRegistrationJson json, PasskeyLoginSettings settings) {
		return new PasskeyLoginCoordinator(storage, ceremonies,
				new PasskeyLoginLibrary(PasskeyRegistrationSettings.RP_ID, settings.origin()),
				json, PasskeyRegistrationSettings.RP_ID, settings.origin());
	}
}
