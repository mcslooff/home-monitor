package nl.tufa.poc.bme680.measurement.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;

@Configuration(proxyBeanMethods = false)
public class MeasurementReadConfiguration {
	@Bean
	ReadMeasurements readMeasurements(MeasurementReadRepository repository) {
		return new ReadMeasurements(repository);
	}
}
