package nl.tufa.poc.bme680.remeha.infrastructure;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.StandardEnvironment;

import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;

/** Real configuration, no database or provider: external environment/secrets are excluded. */
class RemehaCollectionConfigurationTest {
	@Test
	void testDefaultMakesWorkerAvailableButDoesNotBypassConsentAdmission() {
		try (var context = open()) {
			var collector = context.getBean(RemehaCollector.class);
			assertTrue(collector.available());
			assertTrue(context.getBean(RemehaCollectionWorker.class).isRunning());
			collector.runOnce();
			verifyNoInteractions(context.getBean(RemehaAuthentication.class), context.getBean(RemehaDashboardClient.class),
					context.getBean(RemehaEnergyClient.class));
		}
	}

	@Test
	void testExplicitFalseStillStopsWorkerAndAllCollectionAdmission() {
		try (var context = open("REMEHA_COLLECTION_ENABLED=false")) {
			var collector = context.getBean(RemehaCollector.class);
			assertFalse(collector.available());
			assertFalse(context.getBean(RemehaCollectionWorker.class).isRunning());
			collector.runOnce();
			verifyNoInteractions(context.getBean(RemehaAuthentication.class), context.getBean(RemehaDashboardClient.class),
					context.getBean(RemehaEnergyClient.class));
		}
	}

	private ConfigurableApplicationContext open(String... properties) {
		var environment = new StandardEnvironment();
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		return new SpringApplicationBuilder(RemehaCollectionConfiguration.class, Dependencies.class)
				.web(WebApplicationType.NONE).environment(environment)
				.initializers(app -> TestPropertyValues.of(properties).applyTo(app))
				.run("--spring.config.location=classpath:/application.yml", "--spring.config.import=",
						"--spring.config.additional-location=");
	}

	@TestConfiguration
	static class Dependencies {
		@Bean
		RemehaCollectionSettingsStore settings() {
			var settings = mock(RemehaCollectionSettingsStore.class);
			when(settings.current()).thenReturn(RemehaCollectionSettings.defaults());
			return settings;
		}

		@Bean
		RemehaAuthentication authentication() {
			return mock(RemehaAuthentication.class);
		}

		@Bean
		RemehaCollectionStore store() {
			var store = mock(RemehaCollectionStore.class);
			when(store.claim(any())).thenReturn(Optional.empty());
			return store;
		}

		@Bean
		@Primary
		RemehaDashboardClient client() {
			return mock(RemehaDashboardClient.class);
		}

		@Bean
		RemehaEnergyRepository energyRepository() {
			return mock(RemehaEnergyRepository.class);
		}

		@Bean
		@Primary
		RemehaEnergyClient energyClient() {
			return mock(RemehaEnergyClient.class);
		}
	}
}
