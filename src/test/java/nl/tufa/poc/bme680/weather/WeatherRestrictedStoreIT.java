package nl.tufa.poc.bme680.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;
import java.util.UUID;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mariadb.MariaDBContainer;

import nl.tufa.poc.bme680.dashboard.WeatherFixtures;
import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;
import nl.tufa.poc.bme680.TestContainerResources;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.StoreResult;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.JpaWeatherImportControl;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.JpaWeatherRepositoryAdapter;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.SpringDataWeatherObservationRepository;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.WeatherObservationEntity;

/** Positive permitted operations with precisely the production weather grants, on its own disposable server. */
@Timeout(120)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WeatherRestrictedStoreIT {
	private MariaDBContainer database;
	private ConfigurableApplicationContext context;
	private WeatherRepository repository;

	@BeforeAll
	void start() {
		database = TestContainerResources.limited(new MariaDBContainer("mariadb:11.8"));
		database.start();
		TestContainerResources.verify(database);
		var root = new DriverManagerDataSource(database.getJdbcUrl(), "root", database.getPassword());
		Flyway.configure().dataSource(root).cleanDisabled(true).load().migrate();
		var jdbc = new JdbcTemplate(root);
		String password = UUID.randomUUID().toString();
		jdbc.execute("CREATE USER 'weather_runtime'@'%' IDENTIFIED BY '" + password + "'");
		String schema = database.getDatabaseName();
		jdbc.execute("GRANT SELECT, INSERT ON `" + schema + "`.* TO 'weather_runtime'@'%'");
		jdbc.execute("GRANT UPDATE (id,readings,last_supplemented_at) ON `" + schema
				+ "`.weather_observation TO 'weather_runtime'@'%'");
		jdbc.execute("GRANT UPDATE (checkpoint,next_attempt_at,lease_owner,lease_until) ON `" + schema
				+ "`.weather_import_control TO 'weather_runtime'@'%'");
		context = new SpringApplicationBuilder(Configuration.class).web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of("spring.datasource.url=" + database.getJdbcUrl(),
						"spring.datasource.username=weather_runtime", "spring.datasource.password=" + password,
						"spring.flyway.enabled=false").applyTo(app)).run();
		repository = context.getBean(WeatherRepository.class);
	}

	@AfterAll
	void close() {
		try {
			if (context != null) {
				context.close();
			}
		} finally {
			if (database != null) {
				database.close();
			}
		}
	}

	@Test
	void testInitialStoreReplaySupplementConflictAndControlWithExactColumnGrants() {
		Instant measured = Instant.parse("2026-01-01T00:00:00Z");
		var first = WeatherFixtures.row(measured).observation();
		assertEquals(StoreResult.STORED, repository.store(first));
		assertEquals(StoreResult.UNCHANGED, repository.store(first));
		var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
		values.putAll(first.values());
		values.put(WeatherParameter.rh, new WeatherValue(BigDecimal.TEN, Status.PRESENT));
		var supplement = new WeatherObservation(first.stationId(), measured, measured.plusSeconds(600), values);
		assertEquals(StoreResult.SUPPLEMENTED, repository.store(supplement));
		values.put(WeatherParameter.ta, new WeatherValue(BigDecimal.TEN, Status.PRESENT));
		assertEquals(StoreResult.CONFLICT, repository.store(new WeatherObservation(first.stationId(), measured,
				measured.plusSeconds(1200), values)));
		var stored = repository.find(measured).orElseThrow().observation();
		assertEquals(first.values().get(WeatherParameter.ta), stored.values().get(WeatherParameter.ta));
		assertEquals(BigDecimal.TEN, stored.values().get(WeatherParameter.rh).number());
		assertEquals(measured, repository.latest().orElseThrow().observation().measuredAt());
		assertEquals(1, repository.history(measured, measured.plusSeconds(1), null, 600).observations().size());
		var control = context.getBean(WeatherImportControl.class);
		assertTrue(control.claim(measured).isEmpty());
		var lease = control.claim(measured.plusSeconds(195)).orElseThrow();
		control.complete(lease, measured.plusSeconds(196), measured, false);
		assertEquals(measured, control.status().progress().lastGoodMeasuredAt());
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = WeatherObservationEntity.class)
	@EnableJpaRepositories(basePackageClasses = SpringDataWeatherObservationRepository.class)
	@Import({JpaWeatherRepositoryAdapter.class, JpaWeatherImportControl.class})
	static class Configuration { }
}
