package nl.tufa.poc.bme680.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import nl.tufa.poc.bme680.weather.application.WeatherImporter;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadClient;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;
import nl.tufa.poc.bme680.weather.infrastructure.WeatherImportConfiguration;
import nl.tufa.poc.bme680.weather.infrastructure.WeatherImportWorker;

class WeatherImportConfigurationTest {
	private final ApplicationContextRunner context = new ApplicationContextRunner()
			.withUserConfiguration(WeatherImportConfiguration.class)
			.withBean(WeatherReadClient.class, () -> mock(WeatherReadClient.class))
			.withBean(WeatherRepository.class, () -> mock(WeatherRepository.class))
			.withBean(WeatherImportControl.class, () -> mock(WeatherImportControl.class));

	@Test
	void testNoWorkerWithoutBothExplicitOptIns() {
		for (String properties : new String[] {"false,false", "true,false", "false,true"}) {
			String[] flags = properties.split(",");
			context.withPropertyValues("weather.knmi.enabled=" + flags[0], "weather.knmi.import-enabled=" + flags[1])
					.run(app -> {
						assertEquals(0, app.getBeansOfType(WeatherImporter.class).size());
						assertEquals(0, app.getBeansOfType(WeatherImportWorker.class).size());
					});
		}
	}

	@Test
	void testDedicatedWorkerStartStopIsIdempotentWithoutExtraExecutors() {
		var worker = new WeatherImportWorker(mock(WeatherImporter.class));
		try {
			assertFalse(worker.isRunning());
			worker.start();
			assertTrue(worker.isRunning());
			worker.start();
			assertTrue(worker.isRunning());
		} finally {
			worker.stop();
			worker.stop();
		}
		assertFalse(worker.isRunning());
	}
}
