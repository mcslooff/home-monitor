package nl.tufa.poc.bme680.remeha.infrastructure;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;
import nl.tufa.poc.bme680.remeha.application.RemehaEnergyIngestion;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionEvents;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaHttpDashboardClient;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaHttpEnergyClient;

@Configuration
public class RemehaCollectionConfiguration {
	@Bean
	public RemehaDashboardClient remehaDashboardClient() {
		return new RemehaHttpDashboardClient();
	}

	@Bean
	public RemehaEnergyClient remehaEnergyClient() {
		return new RemehaHttpEnergyClient();
	}

	@Bean
	public RemehaCollectionEvents remehaCollectionEvents() {
		return new Slf4jRemehaCollectionEvents();
	}

	@Bean
	public RemehaEnergyIngestion remehaEnergyIngestion(RemehaEnergyRepository repository, RemehaEnergyClient client,
			RemehaCollectionEvents events, RemehaCollectionSettingsStore settings) {
		return new RemehaEnergyIngestion(repository, client, events, settings::current);
	}

	@Bean
	public RemehaCollector remehaCollector(RemehaAuthentication authentication, RemehaDashboardClient client,
			RemehaCollectionStore store, RemehaCollectionSettingsStore settings,
			@Value("${remeha.collection.enabled:true}") boolean available, RemehaEnergyIngestion energy, RemehaCollectionEvents events) {
		return new RemehaCollector(authentication, client, store, Clock.systemUTC(),
				() -> Duration.ofMinutes(settings.current().dashboardMinutes()), available, energy, events);
	}

	@Bean
	public RemehaCollectionWorker remehaCollectionWorker(RemehaCollector collector) {
		return new RemehaCollectionWorker(collector);
	}
}
