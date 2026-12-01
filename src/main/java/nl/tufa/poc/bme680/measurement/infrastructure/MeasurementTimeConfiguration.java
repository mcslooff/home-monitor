package nl.tufa.poc.bme680.measurement.infrastructure;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MeasurementTimeConfiguration.Settings.class)
public class MeasurementTimeConfiguration {
	@Bean
	public MeasurementTimePolicy measurementTimePolicy(Settings settings) {
		return new MeasurementTimePolicy(settings.earliestTimestamp(), settings.futureTolerance());
	}

	@Bean
	public Clock measurementClock() {
		return Clock.systemUTC();
	}

	@ConfigurationProperties(prefix = "measurement")
	public record Settings(Instant earliestTimestamp, Duration futureTolerance) {
	}
}
