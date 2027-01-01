package nl.tufa.poc.bme680.heating.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository;

@Configuration(proxyBeanMethods = false)
public class HeatingAnalysisConfiguration {
	@Bean
	public ReadHeatingAnalysis heatingAnalysis(HeatingReadRepository repository) { return new ReadHeatingAnalysis(repository); }
}
