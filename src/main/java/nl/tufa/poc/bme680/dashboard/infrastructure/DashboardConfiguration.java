package nl.tufa.poc.bme680.dashboard.infrastructure;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Collectors;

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
			@Value("${dashboard.stale-after:PT5M}") Duration staleAfter,
			@Value("${dashboard.indoor-sensor-ids:}") String indoorSensorIds) {
		var indoor = Arrays.stream(indoorSensorIds.split(",")).map(String::strip)
				.filter(id -> !id.isEmpty()).collect(Collectors.toUnmodifiableSet());
		return new ReadLiveMeasurements(measurements, clock, staleAfter, indoor);
	}

	@Bean
	ReadHistoricalMeasurements historicalMeasurements(ReadMeasurements measurements, Clock clock,
			@Value("${dashboard.stale-after:PT5M}") Duration gap) {
		return new ReadHistoricalMeasurements(measurements, clock, gap);
	}
}
