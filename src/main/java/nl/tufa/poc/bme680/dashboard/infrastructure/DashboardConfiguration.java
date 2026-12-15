package nl.tufa.poc.bme680.dashboard.infrastructure;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements;
import nl.tufa.poc.bme680.dashboard.application.ReadHistoricalMeasurements;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;

@Configuration(proxyBeanMethods = false)
public class DashboardConfiguration {
	@Bean
	ReadWeather weatherRead(WeatherRepository repository, WeatherImportControl control, Clock clock,
			@Value("${weather.knmi.enabled:false}") boolean clientEnabled,
			@Value("${weather.knmi.import-enabled:false}") boolean importEnabled) {
		return new ReadWeather(repository, control, clock, clientEnabled && importEnabled);
	}

	@Bean
	ReadLiveMeasurements liveMeasurements(ReadMeasurements measurements, Clock clock,
			@Value("${dashboard.stale-after:PT5M}") Duration staleAfter) {
		return new ReadLiveMeasurements(measurements, clock, staleAfter);
	}

	@Bean
	ReadHistoricalMeasurements historicalMeasurements(ReadMeasurements measurements, Clock clock,
			@Value("${dashboard.stale-after:PT5M}") Duration gap) {
		return new ReadHistoricalMeasurements(measurements, clock, gap);
	}
}
