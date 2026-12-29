package nl.tufa.poc.bme680.remeha.infrastructure;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaHttpDashboardClient;

@Configuration
public class RemehaCollectionConfiguration {
	@Bean
	public RemehaDashboardClient remehaDashboardClient() {
		return new RemehaHttpDashboardClient();
	}

	@Bean
	public RemehaCollector remehaCollector(RemehaAuthentication authentication, RemehaDashboardClient client,
			RemehaCollectionStore store, @Value("${remeha.collection.interval-seconds:60}") long interval,
			@Value("${remeha.collection.enabled:true}") boolean available) {
		return new RemehaCollector(authentication, client, store, Clock.systemUTC(), Duration.ofSeconds(interval), available);
	}

	@Bean
	public RemehaCollectionWorker remehaCollectionWorker(RemehaCollector collector) {
		return new RemehaCollectionWorker(collector);
	}
}
