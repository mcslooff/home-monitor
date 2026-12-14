package nl.tufa.poc.bme680.weather.infrastructure;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.weather.application.WeatherImporter;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadClient;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;

@Configuration
@ConditionalOnProperty(prefix = "weather.knmi", name = {"enabled", "import-enabled"}, havingValue = "true")
public class WeatherImportConfiguration {
	@Bean
	public WeatherImporter weatherImporter(WeatherReadClient client, WeatherRepository repository, WeatherImportControl control) {
		return new WeatherImporter(client, repository, control, Clock.systemUTC());
	}

	@Bean
	public WeatherImportWorker weatherImportWorker(WeatherImporter importer) {
		return new WeatherImportWorker(importer);
	}
}
