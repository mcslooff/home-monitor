package nl.tufa.poc.bme680.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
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

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.weather.application.WeatherImporter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportLease;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadClient;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure.Reason;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.JpaWeatherImportControl;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.JpaWeatherRepositoryAdapter;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.SpringDataWeatherImportControlRepository;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.WeatherImportControlEntity;

@Timeout(120)
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WeatherImportIT {
	private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
	private DatabaseFixture database;
	private ConfigurableApplicationContext context;
	private WeatherImportControl control;
	private JdbcTemplate jdbc;

	@BeforeAll
	void start(DatabaseFixture fixture) {
		database = fixture;
		jdbc = new JdbcTemplate(database.dataSource());
		open();
	}

	private void open() {
		context = new SpringApplicationBuilder(Configuration.class).web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of(database.springProperties()).applyTo(app)).run();
		control = context.getBean(WeatherImportControl.class);
	}

	@BeforeEach
	void resetOwnedControl() {
		jdbc.update("UPDATE weather_import_control SET checkpoint='{}',next_attempt_at=NULL,lease_owner=NULL,lease_until=NULL WHERE id=1");
	}

	@AfterAll
	void close() {
		context.close();
		database.close();
	}

	@Test
	void testFirstActivationIsPersistedWithoutNetworkOrHistoricalImport() {
		assertNull(control.status().progress().activatedAt());
		assertTrue(control.claim(START.plusNanos(1)).isEmpty());
		assertEquals(START.plusNanos(1), control.status().progress().activatedAt());
		assertTrue(control.claim(START.plusSeconds(794)).isEmpty());
		var first = control.claim(START.plusSeconds(795)).orElseThrow();
		assertEquals(START.plusSeconds(600), first.window().from());
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM weather_observation", Integer.class));
	}

	@Test
	void testRequestSpacingAndProgressSurviveContextRestart() {
		var lease = first();
		control.complete(lease, START.plusSeconds(196), START, false);
		context.close();
		open();
		assertEquals(START, control.status().progress().lastGoodMeasuredAt());
		assertEquals(START.plusSeconds(196), control.status().progress().lastSuccessfulImportAt());
		assertEquals(START.plusSeconds(376), control.status().nextAttemptAt());
		assertTrue(control.claim(START.plusSeconds(200)).isEmpty());
	}

	@Test
	void testSharedDurableAdmissionNeverExceedsTwentyInRollingHourIncludingRepair() {
		control.claim(START);
		var attempts = new ArrayList<Instant>();
		Instant beginning = START.plusSeconds(7 * 86400L + 195);
		for (int minute = 0; minute < 180; minute++) {
			Instant now = beginning.plusSeconds(minute * 60L);
			var lease = control.claim(now);
			if (lease.isPresent()) {
				attempts.add(now);
				control.complete(lease.get(), now, null, false);
			}
		}
		assertTrue(attempts.size() > 18, "Must exercise repair as well as current-data admission");
		for (int i = 0; i < attempts.size(); i++) {
			Instant now = attempts.get(i);
			assertTrue(attempts.stream().filter(t -> t.isAfter(now.minusSeconds(3600)) && !t.isAfter(now)).count() <= 20);
			if (i > 0) {
				assertFalse(now.isBefore(attempts.get(i - 1).plusSeconds(180)));
			}
		}
	}

	@Test
	void testConcurrentClaimsHaveSingleOwnerAndExpiredOwnerCannotAdvanceCheckpoint() throws Exception {
		control.claim(START);
		var go = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var futures = new ArrayList<java.util.concurrent.Future<java.util.Optional<WeatherImportLease>>>();
			for (int i = 0; i < 2; i++) {
				futures.add(executor.submit(() -> {
					assertTrue(go.await(5, TimeUnit.SECONDS));
					return control.claim(START.plusSeconds(195));
				}));
			}
			go.countDown();
			var results = List.of(futures.get(0).get(10, TimeUnit.SECONDS), futures.get(1).get(10, TimeUnit.SECONDS));
			assertEquals(1, results.stream().filter(java.util.Optional::isPresent).count());
			var first = results.stream().flatMap(java.util.Optional::stream).findFirst().orElseThrow();
			var replacement = control.claim(START.plusSeconds(795)).orElseThrow();
			assertNotEquals(first.token(), replacement.token());
			assertEquals(first.window(), replacement.window());
			assertThrows(WeatherPersistenceFailure.class, () -> control.complete(first, START.plusSeconds(796), START, false));
			assertNull(control.status().progress().lastSuccessfulImportAt());
			control.complete(replacement, START.plusSeconds(796), START, false);
			assertEquals(START.plusSeconds(796), control.status().progress().lastSuccessfulImportAt());
		}
	}

	@Test
	void testRetryAfterAndAuthStopPersistAcrossRestartWithoutLosingLastGoodTime() {
		var first = first();
		control.complete(first, START.plusSeconds(195), START, false);
		var second = control.claim(START.plusSeconds(795)).orElseThrow();
		control.failed(second, START.plusSeconds(795), "REMOTE", START.plusSeconds(86400), false);
		context.close();
		open();
		assertTrue(control.claim(START.plusSeconds(7200)).isEmpty());
		assertEquals(START, control.status().progress().lastGoodMeasuredAt());
		assertEquals(START.plusSeconds(195), control.status().progress().lastSuccessfulImportAt());
		assertEquals("REMOTE", control.status().progress().lastFailure());
		assertEquals(START.plusSeconds(795), control.status().progress().lastFailureAt());
		var resumed = control.claim(START.plusSeconds(86400)).orElseThrow();
		control.failed(resumed, START.plusSeconds(86400), "AUTHENTICATION", null, true);
		context.close();
		open();
		assertTrue(control.status().progress().authenticationBlocked());
		assertTrue(control.claim(START.plusSeconds(7 * 86400L)).isEmpty());
	}

	@Test
	void testSafeHttpStatusPersistsWithBackoffAndAuthenticationStopAcrossRestart() {
		var lease = first();
		Instant retry = START.plusSeconds(7200);
		control.failed(lease, START.plusSeconds(195), "REMOTE_HTTP_406", retry, false);
		context.close();
		open();
		assertEquals("REMOTE_HTTP_406", control.status().progress().lastFailure());
		assertEquals(retry, control.status().nextAttemptAt());
		assertTrue(control.claim(retry.minusSeconds(1)).isEmpty());
		var next = control.claim(retry).orElseThrow();
		control.failed(next, retry, "AUTHENTICATION_HTTP_403", null, false);
		assertTrue(control.status().progress().authenticationBlocked());
		assertTrue(control.claim(retry.plusSeconds(86400)).isEmpty());
	}

	@Test
	void testExponentialBackoffSurvivesClientAndContextRestart() {
		var lease = first();
		Instant now = START.plusSeconds(195);
		for (int failure = 1; failure <= 4; failure++) {
			control.failed(lease, now, "TRANSPORT", null, false);
			Instant expected = now.plusSeconds(600L << Math.min(3, failure));
			context.close();
			open();
			assertEquals(expected, control.status().nextAttemptAt());
			assertTrue(control.claim(expected.minusSeconds(1)).isEmpty());
			lease = control.claim(expected).orElseThrow();
			now = expected;
		}
		control.complete(lease, now, START, false);
		assertEquals(0, control.status().progress().consecutiveFailures());
	}

	@Test
	void testUnrepresentablyLongProviderPauseRemainsExactAndStopsRequests() {
		var first = first();
		control.failed(first, START.plusSeconds(195), "REMOTE", Instant.MAX, false);
		context.close();
		open();
		assertEquals(Instant.MAX, control.status().nextAttemptAt());
		assertTrue(control.claim(START.plusSeconds(86400)).isEmpty());
	}

	@Test
	void testMissingCredentialsCannotCrashSensorApplicationOrCauseRequestLoop() {
		control.claim(START);
		var client = mock(WeatherReadClient.class);
		when(client.read(any(), any())).thenThrow(new WeatherReadFailure(Reason.UNCONFIGURED, null));
		var importer = new WeatherImporter(client, context.getBean(WeatherRepository.class), control,
				Clock.fixed(START.plusSeconds(195), ZoneOffset.UTC));
		assertEquals(WeatherImporter.Outcome.FAILED, importer.runOnce());
		assertEquals(WeatherImporter.Outcome.NO_WORK, importer.runOnce());
		verify(client).read(START, START.plusSeconds(1));
		assertEquals("UNCONFIGURED", control.status().progress().lastFailure());
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM weather_observation", Integer.class));
	}

	private WeatherImportLease first() {
		assertTrue(control.claim(START).isEmpty());
		return control.claim(START.plusSeconds(195)).orElseThrow();
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = WeatherImportControlEntity.class)
	@EnableJpaRepositories(basePackageClasses = SpringDataWeatherImportControlRepository.class)
	@Import({JpaWeatherImportControl.class, JpaWeatherRepositoryAdapter.class})
	static class Configuration {
	}
}
