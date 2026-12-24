package nl.tufa.poc.bme680.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.transaction.PlatformTransactionManager;

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.HttpUserEntity;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementEntity;
import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherSource;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.weather.domain.port.InvalidWeatherInputException;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.StoreResult;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.JpaWeatherRepositoryAdapter;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.SpringDataWeatherConflictRepository;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.SpringDataWeatherObservationRepository;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.WeatherConflictEntity;
import nl.tufa.poc.bme680.weather.infrastructure.persistence.WeatherObservationEntity;

@Timeout(120)
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WeatherStoreIT {
	private DatabaseFixture database;
	private ConfigurableApplicationContext context;
	private JdbcTemplate jdbc;
	private WeatherRepository repository;
	private Map<String, List<Map<String, Object>>> legacy;
	private Instant start;
	private int sequence;

	@BeforeAll
	void start(DatabaseFixture fixture) {
		database = fixture;
		assertNull(database.flyway().info().current(), "Weather migration fixture must start empty");
		Flyway.configure().dataSource(database.dataSource()).target("9").load().migrate();
		jdbc = new JdbcTemplate(database.dataSource());
		String hash = "{bcrypt}$2a$04$" + ".".repeat(53);
		jdbc.update("INSERT INTO http_user(username,password_hash,enabled) VALUES('weather83seed',?,1)", hash);
		jdbc.update("INSERT INTO http_user_role(user_id,role) SELECT id,'USER' FROM http_user WHERE username='weather83seed'");
		jdbc.update("""
				INSERT INTO mqtt_identity(username,password_hash,enabled,principal_kind)
				VALUES('weather83seed',?,1,'SERVICE')
				""", hash);
		jdbc.update("""
				INSERT INTO mqtt_grant(identity_id,topic,permission)
				SELECT id,'sensors/weather83seed/measur','PUBLISH' FROM mqtt_identity WHERE username='weather83seed'
				""");
		jdbc.update("INSERT INTO http_user_reservation(username) VALUES('weather83retired')");
		jdbc.update("INSERT INTO mqtt_identity_reservation(username,device_id) VALUES('weather83retired','weather83retired')");
		jdbc.update("""
				INSERT INTO measurement(device_id,station_name,measured_at,received_at,
					temperature,humidity,air_pressure,gas_resistance,battery_voltage,
					calculation_version,dew_point_temperature,compensated_gas_resistance)
				VALUES('weather83seed','weather83seed','2026-01-01 00:00:00','2026-01-01 00:00:01.123',
					20.123456,50.123456,1000.123456,20.123456,3.123456,1,9.123456,1234567.123456)
				""");
		jdbc.update("UPDATE measurement_calculation_backfill SET last_id=42,processed_rows=1,completed=1 WHERE version=1");
		legacy = snapshot();
		assertEquals(3, database.flyway().migrate().migrationsExecuted);
		open();
	}

	private void open() {
		context = new SpringApplicationBuilder(Configuration.class).web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of(database.springProperties())
						.and("spring.jpa.properties.hibernate.session_factory.statement_inspector=" + WeatherWriteInspector.class.getName())
						.applyTo(app)).run();
		repository = context.getBean(WeatherRepository.class);
	}

	@BeforeEach
	void selectOwnedWindow() {
		WeatherWriteInspector.clear();
		start = Instant.parse("2028-01-01T00:00:00Z").plusSeconds(++sequence * 30L * 86400);
	}

	@Test
	void testInitialSnapshotAndSupplementUpdateOnlyGrantedMutableColumns() {
		var first = with(sample(), WeatherParameter.rh, new WeatherValue(null, Status.MISSING_PARAMETER));
		assertEquals(StoreResult.STORED, repository.store(first));
		var supplement = later(with(first, WeatherParameter.rh, new WeatherValue(BigDecimal.TEN, Status.PRESENT)));
		assertEquals(StoreResult.SUPPLEMENTED, repository.store(supplement));
		assertEquals(java.util.Set.of(java.util.Set.of("readings", "last_supplemented_at")), WeatherWriteInspector.columnSets());
	}

	@Test
	void testLatestUsesSourceTimeNotArrivalAndRetainsPartialSinglePoint() {
		var older = later(sample());
		var newer = new WeatherObservation(older.stationId(), start.plusSeconds(600), start.plusSeconds(800), sample().values());
		repository.store(newer);
		repository.store(older);
		assertEquals(newer.measuredAt(), repository.latest().orElseThrow().observation().measuredAt());
		assertEquals(newer.values(), repository.latest().orElseThrow().observation().values());
	}

	@AfterEach
	void cleanOwnedWindow() {
		String from = start.toString().replace("T", " ").replace("Z", "");
		String to = start.plusSeconds(10 * 86400).toString().replace("T", " ").replace("Z", "");
		jdbc.update("""
				DELETE c FROM weather_conflict c JOIN weather_observation w ON w.id=c.observation_id
				WHERE w.measured_at>=? AND w.measured_at<?
				""", from, to);
		jdbc.update("DELETE FROM weather_observation WHERE measured_at>=? AND measured_at<?", from, to);
	}

	@AfterAll
	void close() {
		if (context != null) {
			context.close();
		}
		if (database != null) {
			database.close();
		}
	}

	@Test
	void testCurrentMigrationAndWeatherWritesPreserveV9RawDerivedIdentityAndCheckpoint() {
		assertEquals("12", database.flyway().info().current().getVersion().getVersion());
		assertEquals(0, database.flyway().migrate().migrationsExecuted);
		database.flyway().validate();
		assertEquals(StoreResult.STORED, repository.store(sample()));
		assertEquals(legacy, snapshot());
		assertEquals(0, jdbc.queryForObject("""
				SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS
				WHERE CONSTRAINT_SCHEMA=DATABASE() AND TABLE_NAME='weather_observation'
				""", Integer.class));
	}

	@Test
	void testExactNumbersStatusesSourceAndUtcTimesSurviveContextReopen() {
		var sample = sample();
		var original = TimeZone.getDefault();
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"));
			assertEquals(StoreResult.STORED, repository.store(sample));
			context.close();
			open();
			var stored = repository.find(start).orElseThrow();
			assertEquals(WeatherSource.ROTTERDAM, stored.source());
			assertEquals(sample.values(), stored.observation().values());
			assertEquals(start, stored.observation().measuredAt());
			assertEquals(sample.receivedAt().truncatedTo(ChronoUnit.MICROS), stored.observation().receivedAt());
			assertEquals(sample.receivedAt(), stored.fieldReceivedAt().get(WeatherParameter.ta));
			assertNull(stored.lastSupplementedAt());
			assertEquals(Status.UNKNOWN_CODE, stored.observation().values().get(WeatherParameter.pwc).status());
		} finally {
			TimeZone.setDefault(original);
		}
	}

	@Test
	void testReplayScaleAndMissingOrInvalidCandidatesNeverEraseGoodValues() {
		var sample = sample();
		assertEquals(StoreResult.STORED, repository.store(sample));
		assertEquals(StoreResult.UNCHANGED, repository.store(sample));
		assertEquals(StoreResult.UNCHANGED, repository.store(with(sample, WeatherParameter.ff,
				new WeatherValue(new BigDecimal("1.000"), Status.PRESENT))));
		assertEquals(StoreResult.UNCHANGED, repository.store(with(sample, WeatherParameter.ta,
				new WeatherValue(null, Status.NULL_VALUE))));
		assertEquals(StoreResult.UNCHANGED, repository.store(with(sample, WeatherParameter.ta,
				new WeatherValue(BigDecimal.TEN, Status.INVALID))));
		assertEquals(sample.values(), repository.find(start).orElseThrow().observation().values());
		assertEquals(0, conflicts());
	}

	@Test
	void testSupplementKeepsFirstReceiptAndRecordsFieldReceiptWithoutFictionalZero() {
		var sample = sample();
		var partial = with(sample, WeatherParameter.ta, new WeatherValue(null, Status.MISSING_PARAMETER));
		assertEquals(StoreResult.STORED, repository.store(partial));
		assertEquals(Status.MISSING_PARAMETER, repository.find(start).orElseThrow().observation().values().get(WeatherParameter.ta).status());
		assertEquals(StoreResult.SUPPLEMENTED, repository.store(later(sample)));
		var stored = repository.find(start).orElseThrow();
		assertEquals(sample.values(), stored.observation().values());
		assertEquals(partial.receivedAt().truncatedTo(ChronoUnit.MICROS), stored.observation().receivedAt());
		assertEquals(later(sample).receivedAt().truncatedTo(ChronoUnit.MICROS), stored.lastSupplementedAt());
		assertEquals(later(sample).receivedAt(), stored.fieldReceivedAt().get(WeatherParameter.ta));
		assertEquals(partial.receivedAt(), stored.fieldReceivedAt().get(WeatherParameter.ff));
		assertEquals(StoreResult.UNCHANGED, repository.store(later(sample)));
	}

	@Test
	void testConflictsAreAtomicIdempotentAndDoNotReplaceOriginalCodeOrNumber() {
		var sample = sample();
		var partial = with(sample, WeatherParameter.dd, new WeatherValue(null, Status.NULL_VALUE));
		repository.store(partial);
		var incoming = with(later(sample), WeatherParameter.ta, new WeatherValue(new BigDecimal("99"), Status.PRESENT));
		assertEquals(StoreResult.SUPPLEMENTED_WITH_CONFLICT, repository.store(incoming));
		assertEquals(StoreResult.UNCHANGED, repository.store(incoming));
		assertEquals(StoreResult.UNCHANGED, repository.store(with(incoming, WeatherParameter.ta,
				new WeatherValue(new BigDecimal("99.000"), Status.PRESENT))));
		assertEquals(1, conflicts());
		assertEquals(sample.values(), repository.find(start).orElseThrow().observation().values());
		assertEquals("99", jdbc.queryForObject("SELECT candidate_value FROM weather_conflict", String.class));
		assertEquals(StoreResult.CONFLICT, repository.store(with(incoming, WeatherParameter.pwc,
				new WeatherValue(BigDecimal.ZERO, Status.PRESENT))));
		assertEquals(2, conflicts());
		assertEquals(Status.UNKNOWN_CODE, repository.find(start).orElseThrow().observation().values().get(WeatherParameter.pwc).status());
	}

	@Test
	void testFailedConflictInsertRollsBackAuditAndSupplementTogether() {
		var sample = sample();
		repository.store(with(sample, WeatherParameter.dd, new WeatherValue(null, Status.NULL_VALUE)));
		var actual = context.getBean(SpringDataWeatherConflictRepository.class);
		var failing = mock(SpringDataWeatherConflictRepository.class);
		doAnswer(invocation -> {
			actual.saveAndFlush(invocation.getArgument(0));
			throw new IllegalStateException("synthetic storage failure");
		}).when(failing).save(any(WeatherConflictEntity.class));
		var adapter = new JpaWeatherRepositoryAdapter(context.getBean(SpringDataWeatherObservationRepository.class),
				failing, context.getBean(PlatformTransactionManager.class));
		var candidate = with(sample, WeatherParameter.ta, new WeatherValue(BigDecimal.TEN, Status.PRESENT));
		var failure = assertThrows(WeatherPersistenceFailure.class, () -> adapter.store(candidate));
		assertNull(failure.getCause());
		assertEquals(0, conflicts());
		assertEquals(Status.NULL_VALUE, repository.find(start).orElseThrow().observation().values().get(WeatherParameter.dd).status());
		assertEquals(StoreResult.SUPPLEMENTED_WITH_CONFLICT, repository.store(candidate));
	}

	@Test
	void testConcurrentInitialImportAndComplementarySupplementsSerializePerKey() throws Exception {
		var sample = sample();
		var first = with(sample, WeatherParameter.ta, new WeatherValue(null, Status.NULL_VALUE));
		var second = with(sample, WeatherParameter.dd, new WeatherValue(null, Status.MISSING_PARAMETER));
		try (var executor = Executors.newFixedThreadPool(2)) {
			var ready = new CountDownLatch(2);
			var go = new CountDownLatch(1);
			var futures = new ArrayList<java.util.concurrent.Future<StoreResult>>();
			for (var input : List.of(first, second)) {
				futures.add(executor.submit(() -> {
					ready.countDown();
					assertTrue(go.await(5, TimeUnit.SECONDS));
					return repository.store(input);
				}));
			}
			assertTrue(ready.await(5, TimeUnit.SECONDS));
			go.countDown();
			var results = List.of(futures.get(0).get(10, TimeUnit.SECONDS), futures.get(1).get(10, TimeUnit.SECONDS));
			assertTrue(results.contains(StoreResult.STORED));
			assertTrue(results.contains(StoreResult.SUPPLEMENTED));
		}
		assertEquals(sample.values(), repository.find(start).orElseThrow().observation().values());
		assertEquals(0, conflicts());
	}

	@Test
	void testHistoryIsIndexedBoundedHalfOpenAndKeysetPaginated() {
		var sample = sample();
		for (int index = 0; index < 602; index++) {
			repository.store(new WeatherObservation(sample.stationId(), start.plusSeconds(index * 600L), sample.receivedAt(), sample.values()));
		}
		var first = repository.history(start, start.plusSeconds(601 * 600L), null, 600);
		assertEquals(600, first.observations().size());
		assertEquals(start.plusSeconds(599 * 600L), first.nextAfter());
		var second = repository.history(start, start.plusSeconds(601 * 600L), first.nextAfter(), 600);
		assertEquals(1, second.observations().size());
		assertEquals(start.plusSeconds(600 * 600L), second.observations().getFirst().observation().measuredAt());
		assertNull(second.nextAfter());
		assertThrows(InvalidWeatherInputException.class, () -> repository.history(start, start.plusSeconds(600), null, 601));
		assertThrows(InvalidWeatherInputException.class, () -> repository.history(start, start.plusSeconds(367L * 86400), null, 1));
		assertFalse(repository.find(start.minusSeconds(600)).isPresent());
		var plans = jdbc.queryForList("""
				EXPLAIN SELECT * FROM weather_observation WHERE provider='KNMI'
				AND collection_name='10-minute-in-situ-meteorological-observations'
				AND station_id='0-20000-0-06344' AND measured_at >= ? AND measured_at < ?
				ORDER BY measured_at LIMIT 2
				""", start.toString().replace("T", " ").replace("Z", ""),
				start.plusSeconds(600).toString().replace("T", " ").replace("Z", ""));
		assertEquals("uq_weather_source_time", plans.getFirst().get("key"));
	}

	@Test
	void testInvalidInputCannotLeavePlaceholderOrChangeLegacyData() {
		var sample = sample();
		assertThrows(InvalidWeatherInputException.class, () -> repository.store(new WeatherObservation("different",
				start, sample.receivedAt(), sample.values())));
		assertThrows(InvalidWeatherInputException.class, () -> repository.store(new WeatherObservation(sample.stationId(),
				start.plusNanos(1), sample.receivedAt(), sample.values())));
		assertThrows(InvalidWeatherInputException.class, () -> repository.store(with(sample, WeatherParameter.ta,
				new WeatherValue(null, Status.PRESENT))));
		assertThrows(InvalidWeatherInputException.class, () -> repository.store(with(sample, WeatherParameter.ta,
				new WeatherValue(new BigDecimal("1".repeat(1001)), Status.PRESENT))));
		assertTrue(repository.find(start).isEmpty());
		assertEquals(legacy, snapshot());
	}

	private WeatherObservation sample() {
		var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
		for (var parameter : WeatherParameter.values()) {
			values.put(parameter, new WeatherValue(BigDecimal.ONE, Status.PRESENT));
		}
		values.put(WeatherParameter.ta, new WeatherValue(new BigDecimal("10.123456789012345678901234567890123456789"), Status.PRESENT));
		values.put(WeatherParameter.pwc, new WeatherValue(new BigDecimal("999"), Status.UNKNOWN_CODE));
		values.put(WeatherParameter.dd, new WeatherValue(new BigDecimal("990"), Status.UNKNOWN_CODE));
		values.put(WeatherParameter.R1H, new WeatherValue(BigDecimal.ZERO, Status.PRESENT));
		return new WeatherObservation(WeatherSource.ROTTERDAM.stationId(), start, start.plusSeconds(60).plusNanos(123456789), values);
	}

	private WeatherObservation with(WeatherObservation input, WeatherParameter parameter, WeatherValue value) {
		var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
		values.putAll(input.values());
		values.put(parameter, value);
		return new WeatherObservation(input.stationId(), input.measuredAt(), input.receivedAt(), values);
	}

	private WeatherObservation later(WeatherObservation input) {
		return new WeatherObservation(input.stationId(), input.measuredAt(), input.receivedAt().plusSeconds(3600), input.values());
	}

	private int conflicts() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM weather_conflict", Integer.class);
	}

	private Map<String, List<Map<String, Object>>> snapshot() {
		var result = new LinkedHashMap<String, List<Map<String, Object>>>();
		// Names originate only from this test-owned schema, not application/user input.
		for (String table : jdbc.queryForList("SHOW TABLES", String.class)) {
			// Compare only the pre-existing V9 tables, not new additive tables from later migrations.
			if (!table.startsWith("weather_") && !table.equals("flyway_schema_history")
					&& (legacy == null || legacy.containsKey(table))) {
				result.put(table, jdbc.queryForList("SELECT * FROM `" + table + "`"));
			}
		}
		return result;
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = {WeatherObservationEntity.class, MeasurementEntity.class, HttpUserEntity.class})
	@EnableJpaRepositories(basePackageClasses = SpringDataWeatherObservationRepository.class)
	@Import(JpaWeatherRepositoryAdapter.class)
	static class Configuration {
	}
}
