package nl.tufa.poc.bme680.measurement;

import static nl.tufa.poc.bme680.measurement.MeasurementSamples.persisted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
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
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant.Permission;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity.Kind;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.MqttIdentityRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.HttpUserEntity;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.IdentityConstraintProbeRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.JpaHttpUserRepositoryAdapter;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.JpaMqttIdentityRepositoryAdapter;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementTimeException;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementTimeConfiguration;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.JpaMeasurementRepositoryAdapter;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementConstraintProbeRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementEntity;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.SpringDataMeasurementRepository;
import nl.tufa.poc.bme680.security.WebSecurity;

@Timeout(90)
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MeasurementStoreIT {
	private static DatabaseFixture database;
	private static String seedPrefix;
	private static HttpUser seedUser;
	private static MqttIdentity seedDevice;
	private static MqttGrant seedGrant;
	private ConfigurableApplicationContext context;
	private MeasurementRepository measurements;
	private MeasurementConstraintProbeRepository probes;
	private String prefix;
	private boolean customConfiguration;

	@BeforeAll
	void migrateExistingIdentityDatabase(@DatabaseFixtureExtension.Migration DatabaseFixture fixture) {
		database = fixture;
		assertNull(database.flyway().info().current(), "Migration fixture must be a separate empty test database");
		seedPrefix = "seed27" + UUID.randomUUID().toString().replace("-", "");
		// Current HTTP entity has a V6 column; seed V4 with explicit legacy queries.
		// The upgraded context below still validates the complete current schema.
		try (var legacy = context(LegacyConfiguration.class, "spring.flyway.target=4",
				"spring.jpa.hibernate.ddl-auto=none")) {
			assertEquals("4", database.flyway().info().current().getVersion().getVersion());
			var hash = new PasswordHash(new WebSecurity().passwordEncoder().encode("test-only-storage-seed"));
			var legacyUsers = legacy.getBean(IdentityConstraintProbeRepository.class);
			legacyUsers.insertLegacyUser(seedPrefix, hash.encoded());
			long userId = legacyUsers.legacyUserId(seedPrefix);
			legacyUsers.insertRole(userId, "ADMIN");
			legacyUsers.insertRole(userId, "USER");
			seedUser = new HttpUser(userId, seedPrefix, hash, true, Set.of(Role.ADMIN, Role.USER));
			var identities = legacy.getBean(MqttIdentityRepository.class);
			seedDevice = identities.save(new MqttIdentity(null, seedPrefix, hash, true, Kind.DEVICE, seedPrefix, 7));
			seedGrant = new MqttGrant(seedDevice.id(), "sensors/" + seedPrefix + "/measur", Permission.PUBLISH);
			identities.addGrant(seedGrant);
		}
		assertEquals(10, database.flyway().migrate().migrationsExecuted);
		reopenContext();
	}

	@AfterAll
	void cleanSeedAndStopDatabase() {
		if (database != null) {
			try {
				if (context != null) {
					if (seedUser != null) {
						var identities = context.getBean(IdentityConstraintProbeRepository.class);
						identities.deleteGrants(seedPrefix + "%");
						identities.deleteMqttIdentities(seedPrefix + "%");
						identities.deleteRoles(seedPrefix + "%");
						identities.deleteUsers(seedPrefix + "%");
					}
				}
			} finally {
				if (context != null) {
					context.close();
				}
				database.close();
			}
		}
	}

	@BeforeEach
	void selectOwnedRows() {
		prefix = "m27" + UUID.randomUUID().toString().replace("-", "");
	}

	@AfterEach
	void cleanOwnedRowsAndRestoreConfiguration() {
		if (context != null) {
			try {
				probes.deleteOwnedMeasurements(prefix + "%");
				var identities = context.getBean(IdentityConstraintProbeRepository.class);
				identities.deleteGrants(prefix + "%");
				identities.deleteMqttIdentities(prefix + "%");
			} finally {
				if (customConfiguration) {
					reopenContext();
				}
			}
		}
	}

	@Test
	void testUpgradePreservesV4IdentityDataAndCreatesOnlyRequiredIndexesAndColumns() {
		assertEquals(seedUser, context.getBean(HttpUserRepository.class).findByUsername(seedPrefix).orElseThrow());
		var identities = context.getBean(MqttIdentityRepository.class);
		assertEquals(seedDevice, identities.findByUsername(seedPrefix).orElseThrow());
		assertEquals(List.of(seedGrant), identities.findGrants(seedDevice.id()));
		assertEquals("14", database.flyway().info().current().getVersion().getVersion());
		assertEquals(0, database.flyway().migrate().migrationsExecuted);
		database.flyway().validate();
		assertEquals(5, probes.exactDecimalColumnCount());
		assertEquals(2, probes.indexCount()); // Primary key plus device/time unique index.
		assertEquals(0, probes.foreignKeyCount());
	}

	@Test
	void testExactValuesCaseSensitiveIdentityAndTimestampExtremesSurviveReopening() {
		var sample = MeasurementSamples.reading(prefix + "Room");
		var lower = MeasurementSamples.reading(prefix + "room");
		var upperTime = withTimes(MeasurementSamples.withTemperature(MeasurementSamples.reading(prefix + "max"),
				"99999999999999.999999"), Instant.ofEpochSecond(253402300799L),
				Instant.ofEpochSecond(253402300799L).plusMillis(999));
		var lowerTime = withTimes(MeasurementSamples.reading(prefix + "min"),
				Instant.parse("2020-01-01T00:00:00Z"), sample.receivedAt());
		for (var value : List.of(sample, lower, upperTime, lowerTime)) {
			assertEquals(StoreResult.STORED, measurements.store(value));
		}
		reopenContext();
		for (var value : List.of(sample, lower, upperTime, lowerTime)) {
			assertEquals(persisted(value), measurements.find(value.deviceId(), value.measuredAt()).orElseThrow());
		}
		assertTrue(measurements.find(prefix + "ROOM", sample.measuredAt()).isEmpty());
		assertTrue(measurements.find(sample.deviceId(), sample.measuredAt().plusSeconds(1)).isEmpty());
		assertEquals(0, database.flyway().migrate().migrationsExecuted);
	}

	@Test
	void testUtcColumnsDoNotShiftWithJvmHibernateOrDatabaseSessionTimeZone() {
		var previous = TimeZone.getDefault();
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"));
			reopenContext("spring.datasource.hikari.maximum-pool-size=1",
					"spring.jpa.properties.hibernate.jdbc.time_zone=Pacific/Honolulu");
			probes.setSessionTimeZone("+09:00");
			assertEquals("+09:00", probes.sessionTimeZone());
			var sample = withTimes(MeasurementSamples.reading(prefix), Instant.parse("2050-06-01T12:30:45Z"),
					Instant.parse("2050-06-01T12:30:46.789Z"));
			assertEquals(StoreResult.STORED, measurements.store(sample));
			assertEquals(persisted(sample), measurements.find(sample.deviceId(), sample.measuredAt()).orElseThrow());
			assertEquals("2050-06-01 12:30:45|2050-06-01 12:30:46.789", probes.storedTimes(prefix));
			assertEquals("+09:00", probes.sessionTimeZone());
		} finally {
			TimeZone.setDefault(previous);
			reopenContext();
		}
	}

	@Test
	void testReplayAndChangedReadingsDoNotOverwriteFirstCommittedSnapshot() {
		var sample = MeasurementSamples.reading(prefix);
		assertEquals(StoreResult.STORED, measurements.store(sample));
		var replay = sample.toBuilder().stationName("renamed").receivedAt(sample.receivedAt().plusSeconds(10))
				.temperature(new BigDecimal("18.2930000")).build();
		assertEquals(StoreResult.DUPLICATE, measurements.store(replay));
		reopenContext();
		assertEquals(StoreResult.DUPLICATE, measurements.store(replay));
		assertEquals(StoreResult.CONFLICT, measurements.store(MeasurementSamples.withTemperature(sample, "18.294")));
		assertEquals(persisted(sample), measurements.find(prefix, sample.measuredAt()).orElseThrow());
		assertEquals(1, probes.countOwnedMeasurements(prefix + "%"));
	}

	@Test
	void testConcurrentInsertsAreArbitratedByTheDatabaseUniqueKey() throws Exception {
		var sample = MeasurementSamples.reading(prefix);
		var start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(4)) {
			var results = new ArrayList<Future<StoreResult>>();
			for (int index = 0; index < 4; index++) {
				results.add(executor.submit(() -> {
					assertTrue(start.await(10, TimeUnit.SECONDS));
					return measurements.store(sample);
				}));
			}
			start.countDown();
			var outcomes = new ArrayList<StoreResult>();
			for (var result : results) {
				outcomes.add(result.get(20, TimeUnit.SECONDS));
			}
			assertEquals(1, outcomes.stream().filter(value -> value == StoreResult.STORED).count());
			assertEquals(3, outcomes.stream().filter(value -> value == StoreResult.DUPLICATE).count());
		}
		assertEquals(1, probes.countOwnedMeasurements(prefix + "%"));
	}

	@Test
	void testDatabaseRequiredFieldsChecksAndFailedTransactionRollback() {
		var temperature = new BigDecimal("18.293");
		var humidity = new BigDecimal("51.787");
		var voltage = new BigDecimal("3.836");
		assertThrows(DataAccessException.class, () -> probes.insert(prefix, "", temperature, humidity, voltage));
		assertThrows(DataAccessException.class, () -> probes.insert(prefix, "living-room", null, humidity, voltage));
		assertThrows(DataAccessException.class, () -> probes.insert(prefix, "living-room",
				new BigDecimal("-274"), humidity, voltage));
		assertThrows(DataAccessException.class, () -> probes.insert(prefix, "living-room",
				temperature, new BigDecimal("101"), voltage));
		assertThrows(DataAccessException.class, () -> probes.insert(prefix, "living-room",
				temperature, humidity, new BigDecimal("5.001")));
		var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		assertThrows(DataAccessException.class, () -> transaction.executeWithoutResult(status -> {
			probes.insert(prefix, "living-room", temperature, humidity, voltage);
			probes.insert(prefix + "invalid", "living-room", temperature, humidity, null);
		}));
		assertEquals(0, probes.countOwnedMeasurements(prefix + "%"));
		var sample = MeasurementSamples.reading(prefix);
		assertEquals(StoreResult.STORED, measurements.store(sample));
		assertThrows(DataAccessException.class, () -> probes.insert(prefix, "living-room", temperature, humidity, voltage));
		assertEquals(persisted(sample), measurements.find(prefix, sample.measuredAt()).orElseThrow());
	}

	@Test
	void testDatabaseRejectsInvalidTimesWithoutChangingStoredReading() {
		var sample = MeasurementSamples.reading(prefix);
		assertEquals(StoreResult.STORED, measurements.store(sample));
		assertThrows(DataAccessException.class, () -> probes.setTimes(prefix,
				"1970-01-01 00:00:00", "2026-12-01 17:40:20.934"));
		assertThrows(DataAccessException.class, () -> probes.setTimes(prefix,
				"2026-11-22 14:40:59", null));
		assertEquals(persisted(sample), measurements.find(prefix, sample.measuredAt()).orElseThrow());
	}

	@Test
	void testConfigurableClockPolicyRejectsUnsynchronizedAndTooFarFutureReadings() {
		var sample = MeasurementSamples.reading(prefix);
		assertThrows(InvalidMeasurementTimeException.class,
				() -> measurements.store(withTimes(sample, Instant.ofEpochSecond(10), sample.receivedAt())));
		var receipt = Instant.parse("2026-12-01T12:00:00Z");
		var withinMinute = withTimes(sample, receipt.plusSeconds(60), receipt);
		var beyondMinute = withTimes(sample, receipt.plusSeconds(61), receipt);
		assertEquals(StoreResult.STORED, measurements.store(withinMinute));
		assertThrows(InvalidMeasurementTimeException.class, () -> measurements.store(beyondMinute));
		assertEquals(1, probes.countOwnedMeasurements(prefix + "%"));
		reopenContext("measurement.future-tolerance=2m", "measurement.earliest-timestamp=2025-01-01T00:00:00Z");
		assertEquals(StoreResult.STORED, measurements.store(beyondMinute));
		assertThrows(InvalidMeasurementTimeException.class, () -> measurements.store(
				withTimes(sample, Instant.parse("2024-12-31T23:59:59Z"), receipt)));
		// Changing admission policy must not make previously stored history unreadable.
		assertTrue(measurements.find(withinMinute.deviceId(), withinMinute.measuredAt()).isPresent());
	}

	@Test
	void testRepositoryCommitIsIndependentOfCallerRollbackAndCredentialLifecycle() {
		var sample = MeasurementSamples.reading(prefix);
		var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		transaction.executeWithoutResult(status -> {
			assertEquals(StoreResult.STORED, measurements.store(sample));
			status.setRollbackOnly();
		});
		var identities = context.getBean(MqttIdentityRepository.class);
		var device = identities.save(new MqttIdentity(null, prefix, seedDevice.passwordHash(), true, Kind.DEVICE, prefix));
		var newHash = new PasswordHash(new WebSecurity().passwordEncoder().encode("test-only-rotated-storage"));
		identities.save(new MqttIdentity(device.id(), prefix, newHash, false, Kind.DEVICE, prefix, 2));
		assertEquals(persisted(sample), measurements.find(prefix, sample.measuredAt()).orElseThrow());
		context.getBean(IdentityConstraintProbeRepository.class).deleteMqttIdentities(prefix + "%");
		assertEquals(persisted(sample), measurements.find(prefix, sample.measuredAt()).orElseThrow());
	}

	@Test
	void testUnavailablePoolDoesNotReturnStoredDuplicateOrAbsentResults() {
		context.getBean(com.zaxxer.hikari.HikariDataSource.class).close();
		try {
			assertThrows(CannotCreateTransactionException.class,
					() -> measurements.store(MeasurementSamples.reading(prefix)));
			assertThrows(CannotCreateTransactionException.class,
					() -> measurements.find(prefix, MeasurementSamples.reading(prefix).measuredAt()));
		} finally {
			reopenContext();
		}
		assertEquals(StoreResult.STORED, measurements.store(MeasurementSamples.reading(prefix)));
	}

	private void reopenContext(String... properties) {
		if (context != null) {
			context.close();
		}
		context = context(RepositoryConfiguration.class, properties);
		measurements = context.getBean(MeasurementRepository.class);
		probes = context.getBean(MeasurementConstraintProbeRepository.class);
		customConfiguration = properties.length != 0;
		assertTrue(!context.containsBean("camelContext"), "Repository fixture must not start Camel");
	}

	private static ConfigurableApplicationContext context(Class<?> configuration, String... properties) {
		return new SpringApplicationBuilder(configuration).web(WebApplicationType.NONE)
				.initializers(application ->
						TestPropertyValues.of(database.springProperties()).and(properties).applyTo(application)).run();
	}

	private static Measurement withTimes(Measurement sample, Instant measuredAt, Instant receivedAt) {
		return sample.toBuilder().measuredAt(measuredAt).receivedAt(receivedAt).build();
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = HttpUserEntity.class)
	@EnableJpaRepositories(basePackageClasses = SpringDataHttpUserRepository.class)
	@Import({JpaHttpUserRepositoryAdapter.class, JpaMqttIdentityRepositoryAdapter.class})
	static class LegacyConfiguration {
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = {HttpUserEntity.class, MeasurementEntity.class})
	@EnableJpaRepositories(basePackageClasses = {SpringDataHttpUserRepository.class, SpringDataMeasurementRepository.class})
	@Import({JpaHttpUserRepositoryAdapter.class, JpaMqttIdentityRepositoryAdapter.class,
			JpaMeasurementRepositoryAdapter.class, MeasurementTimeConfiguration.class})
	static class RepositoryConfiguration {
	}
}
