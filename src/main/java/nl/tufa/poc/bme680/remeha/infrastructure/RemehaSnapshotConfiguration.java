package nl.tufa.poc.bme680.remeha.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.remeha.application.RemehaSnapshots;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository;

@Configuration
public class RemehaSnapshotConfiguration {
	@Bean
	public RemehaSnapshots remehaSnapshots(RemehaSnapshotRepository repository) {
		return new RemehaSnapshots(repository);
	}
}
