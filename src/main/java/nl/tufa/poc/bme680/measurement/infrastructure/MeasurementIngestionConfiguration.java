package nl.tufa.poc.bme680.measurement.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.TransientMeasurementFailure;

@Configuration(proxyBeanMethods = false)
public class MeasurementIngestionConfiguration {
	@Bean
	StoreMeasurement storeMeasurement(MeasurementRepository repository) {
		return new StoreMeasurement(repository, TransientMeasurementFailure::isRetryable, Thread::sleep);
	}
}
