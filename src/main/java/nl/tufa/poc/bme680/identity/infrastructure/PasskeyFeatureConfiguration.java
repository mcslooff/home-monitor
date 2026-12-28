package nl.tufa.poc.bme680.identity.infrastructure;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import nl.tufa.poc.bme680.identity.application.PasskeyFeatureService;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyFeatureRepository;

@Configuration(proxyBeanMethods = false)
public class PasskeyFeatureConfiguration {
	@Bean
	PasskeyFeatureService passkeyFeatureService(PasskeyFeatureRepository features, HttpUserRepository users,
			PasswordVerifier passwords, UserAdministrationTransaction transaction) {
		return new PasskeyFeatureService(features, users, passwords, transaction);
	}

	@Bean(name = "passkeyFeatureBootstrap")
	@DependsOn("httpUserBootstrap")
	@DependsOnDatabaseInitialization
	InitializingBean passkeyFeatureBootstrap(PasskeyFeatureService features,
			@Value("${passkeys.registration.enabled:false}") boolean registrationEnabled,
			@Value("${passkeys.login.enabled:false}") boolean loginEnabled) {
		return () -> features.initialize(registrationEnabled, loginEnabled);
	}
}
