package nl.tufa.poc.bme680.measurement;

import static nl.tufa.poc.bme680.measurement.MeasurementSamples.persisted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.zaxxer.hikari.HikariDataSource;

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException;
import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementIngestionConfiguration;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementTimeConfiguration;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.JpaMeasurementRepositoryAdapter;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementConstraintProbeRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementEntity;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.SpringDataMeasurementRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.TransientMeasurementFailure;

@Timeout(90)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StorageFailureRecoveryIT {
	private static DatabaseFixture database;
	private ConfigurableApplicationContext context;
	private MeasurementRepository repository;
	private MeasurementConstraintProbeRepository probes;
	private String device;

	@BeforeAll
	void startDatabase() {
		database = DatabaseFixture.open();
		startContext();
	}

	@AfterAll
	void stopDatabase() {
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

	@BeforeEach
	void selectOwnedRows() {
		device = "failure29" + UUID.randomUUID().toString().replace("-", "");
	}

	private void startContext() {
		context = new SpringApplicationBuilder(RepositoryConfiguration.class).web(WebApplicationType.NONE)
				.initializers(application -> TestPropertyValues.of(database.springProperties())
						.and("spring.datasource.hikari.maximum-pool-size=2").applyTo(application)).run();
		repository = context.getBean(MeasurementRepository.class);
		probes = context.getBean(MeasurementConstraintProbeRepository.class);
		assertFalse(context.containsBean("camelContext"), "Repository fixture must not start Camel");
	}

	@AfterEach
	void cleanup() {
		if (context != null) {
			probes.deleteOwnedMeasurements(device);
		}
	}

	@Test
	void testPoolAcquisitionIsBoundedAndTheSameRecordCanCommitAfterCapacityReturns() throws Exception {
		var pool = context.getBean(HikariDataSource.class);
		assertEquals(1000, pool.getConnectionTimeout());
		assertEquals("1000", pool.getDataSourceProperties().getProperty("connectTimeout"));
		assertEquals("3000", pool.getDataSourceProperties().getProperty("socketTimeout"));
		var sample = MeasurementSamples.reading(device);
		try (var first = pool.getConnection(); var second = pool.getConnection()) {
			long start = System.nanoTime();
			var failure = assertThrows(MeasurementStorageException.class,
					() -> context.getBean(StoreMeasurement.class).store(sample));
			assertTrue(TransientMeasurementFailure.isRetryable((RuntimeException) failure.getCause()));
			assertElapsedBelow(start, Duration.ofSeconds(5));
		}
		assertEquals(StoreResult.STORED, context.getBean(StoreMeasurement.class).store(sample));
		assertEquals(persisted(sample), repository.find(device, sample.measuredAt()).orElseThrow());
	}

	@Test
	void testActualSessionTimeoutsAreFiniteAndStatementTimeoutIsNotRetried() {
		assertEquals("1|2|2.000000", probes.sessionTimeouts());
		long start = System.nanoTime();
		var failure = assertThrows(DataAccessException.class, () -> probes.slowStatement());
		assertElapsedBelow(start, Duration.ofSeconds(5));
		assertFalse(TransientMeasurementFailure.isRetryable(failure));
		assertEquals(StoreResult.STORED, repository.store(MeasurementSamples.reading(device)));
	}

	@Test
	void testUnconfirmedButActuallyCommittedAttemptResolvesAsDuplicateWithoutOverwrite() {
		var sample = MeasurementSamples.reading(device);
		var attempts = new AtomicInteger();
		MeasurementRepository uncertainCommit = new MeasurementRepository() {
			@Override
			public StoreResult store(Measurement measurement) {
				var result = repository.store(measurement);
				if (attempts.incrementAndGet() == 1) {
					// Inject lost confirmation AFTER a real commit, not a claim of wire-level fault timing.
					throw new org.springframework.transaction.TransactionSystemException("test lost confirmation",
							new java.sql.SQLException("test connection loss", "08006"));
				}
				return result;
			}

			@Override
			public java.util.Optional<Measurement> find(String id, java.time.Instant measuredAt) {
				return repository.find(id, measuredAt);
			}
		};
		var storage = new StoreMeasurement(uncertainCommit, TransientMeasurementFailure::isRetryable, delay -> {
			assertFalse(TransactionSynchronizationManager.isActualTransactionActive(), "Never wait inside a live transaction");
			assertEquals(Duration.ofMillis(100), delay);
		});
		assertEquals(StoreResult.DUPLICATE, storage.storeMqtt(sample));
		assertEquals(2, attempts.get());
		assertEquals(1, probes.countOwnedMeasurements(device));
		assertEquals(persisted(sample), repository.find(device, sample.measuredAt()).orElseThrow());
	}

	@Test
	void testContendedInsertIsBoundedAndRollbackAllowsLaterReplay() throws Exception {
		var lockHeld = new CountDownLatch(1);
		var releaseLock = new CountDownLatch(1);
		var sample = MeasurementSamples.reading(device);
		try (var executor = Executors.newSingleThreadExecutor()) {
			var holder = executor.submit(() -> {
				var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
				transaction.executeWithoutResult(status -> {
					probes.insert(device, "living-room", sample.temperature(), sample.humidity(), sample.batteryVoltage());
					lockHeld.countDown();
					try {
						assertTrue(releaseLock.await(20, TimeUnit.SECONDS));
					} catch (InterruptedException exception) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(exception);
					} finally {
						status.setRollbackOnly();
					}
				});
			});
			try {
				assertTrue(lockHeld.await(5, TimeUnit.SECONDS));
				long start = System.nanoTime();
				var failure = assertThrows(RuntimeException.class, () -> repository.store(sample));
				// Hibernate's remaining transaction deadline can become a JDBC statement
				// timeout before InnoDB reports 1205. Do not relabel 1969 as a deadlock.
				assertTrue(TransientMeasurementFailure.isRetryable(failure)
						|| failure instanceof org.springframework.dao.QueryTimeoutException);
				assertElapsedBelow(start, Duration.ofSeconds(5));
			} finally {
				releaseLock.countDown();
				holder.get(5, TimeUnit.SECONDS);
			}
		}
		assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
		assertEquals(StoreResult.STORED, context.getBean(StoreMeasurement.class).storeMqtt(sample));
		assertEquals(persisted(sample), repository.find(device, sample.measuredAt()).orElseThrow());
		assertEquals(1, probes.countOwnedMeasurements(device));
	}

	@Test
	void testDisposableDatabaseOutageHasNoSuccessAndBoundedMqttAttemptsThenRecovers() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(database.isDisposable(), "Network outage requires a disposable DB");
		var sample = MeasurementSamples.reading(device);
		// Warm the pool first: the outage must exercise existing sockets, not only initial startup.
		assertTrue(repository.find(device, sample.measuredAt()).isEmpty());
		var attempts = new AtomicInteger();
		var storage = new StoreMeasurement(countingRepository(attempts), TransientMeasurementFailure::isRetryable, Thread::sleep);
		database.pause();
		try {
			long start = System.nanoTime();
			assertThrows(MeasurementStorageException.class, () -> storage.store(sample));
			assertEquals(1, attempts.get(), "HTTP has no inline retry");
			assertElapsedBelow(start, Duration.ofSeconds(15));
			attempts.set(0);
			start = System.nanoTime();
			assertThrows(MeasurementStorageException.class, () -> storage.storeMqtt(sample));
			assertEquals(3, attempts.get());
			assertEquals(0, storage.activeCalls());
			assertElapsedBelow(start, Duration.ofSeconds(20));
		} finally {
			database.resume();
		}
		assertTrue(repository.find(device, sample.measuredAt()).isEmpty(), "Failed attempts must not be reported or cached as stored");
		assertEquals(StoreResult.STORED, storage.storeMqtt(sample));
		assertEquals(persisted(sample), repository.find(device, sample.measuredAt()).orElseThrow());
		assertEquals(StoreResult.DUPLICATE, storage.storeMqtt(sample));
	}

	private MeasurementRepository countingRepository(AtomicInteger attempts) {
		return new MeasurementRepository() {
			@Override
			public StoreResult store(Measurement measurement) {
				attempts.incrementAndGet();
				return repository.store(measurement);
			}

			@Override
			public java.util.Optional<Measurement> find(String id, java.time.Instant measuredAt) {
				return repository.find(id, measuredAt);
			}
		};
	}

	private static void assertElapsedBelow(long start, Duration budget) {
		var elapsed = Duration.ofNanos(System.nanoTime() - start);
		assertTrue(elapsed.compareTo(budget) < 0, () -> "Operation exceeded observation budget: " + elapsed);
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = MeasurementEntity.class)
	@EnableJpaRepositories(basePackageClasses = SpringDataMeasurementRepository.class)
	@Import({JpaMeasurementRepositoryAdapter.class, MeasurementTimeConfiguration.class, MeasurementIngestionConfiguration.class})
	static class RepositoryConfiguration {
	}
}
