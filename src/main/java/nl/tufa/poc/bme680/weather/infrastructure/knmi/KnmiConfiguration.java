package nl.tufa.poc.bme680.weather.infrastructure.knmi;

import java.nio.file.Path;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class KnmiConfiguration {
	@Bean(destroyMethod = "close")
	public KnmiEdrClient knmiEdrClient(@Value("${weather.knmi.enabled:false}") boolean enabled,
			@Value("${weather.knmi.api-key-file:}") String keyFile) {
		return new KnmiEdrClient(enabled, keyFile.isBlank() ? null : Path.of(keyFile), Clock.systemUTC());
	}
}
