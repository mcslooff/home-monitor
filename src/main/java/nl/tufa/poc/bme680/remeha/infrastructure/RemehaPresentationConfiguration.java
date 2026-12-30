package nl.tufa.poc.bme680.remeha.infrastructure;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository;

@Configuration(proxyBeanMethods = false)
public class RemehaPresentationConfiguration {
	@Bean
	public ReadRemeha remehaRead(RemehaCollectionStore collection, RemehaCollectionSettingsStore settings,
			RemehaSnapshotRepository snapshots, RemehaEnergyRepository energy, Clock clock,
			@Value("${remeha.collection.enabled:true}") boolean available) {
		return new ReadRemeha(collection, settings, snapshots, energy, clock, available);
	}
}
