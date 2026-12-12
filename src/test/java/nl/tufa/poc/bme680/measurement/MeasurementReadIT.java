package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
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
import org.springframework.transaction.PlatformTransactionManager;

import jakarta.persistence.EntityManagerFactory;
import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.MqttIdentityRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.HttpUserEntity;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.IdentityConstraintProbeRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.JpaMqttIdentityRepositoryAdapter;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;
import nl.tufa.poc.bme680.measurement.application.MeasurementReadException;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementTimeException;
import nl.tufa.poc.bme680.measurement.application.MeasurementSourceNotFoundException;
import nl.tufa.poc.bme680.measurement.application.MeasurementWindowLimitException;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementReadConfiguration;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementTimeConfiguration;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.JpaMeasurementReadRepositoryAdapter;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.JpaMeasurementRepositoryAdapter;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementConstraintProbeRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementEntity;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementReadProbeRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.SpringDataMeasurementRepository;

@Timeout(180)
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MeasurementReadIT {
	private static final Instant START = Instant.parse("2025-01-01T00:00:00Z");
	private DatabaseFixture database;
	private ConfigurableApplicationContext context;
	private ReadMeasurements reads;
	private MeasurementRepository writes;
	private MeasurementReadProbeRepository probes;
	private String prefix;
	private boolean largeFixture;

	@BeforeAll
	void start(DatabaseFixture fixture) {
		database = fixture;
		open();
	}

	private void open(String... properties) {
		context = new SpringApplicationBuilder(Configuration.class).web(WebApplicationType.NONE)
				.initializers(app -> TestPropertyValues.of(database.springProperties())
						.and("spring.jpa.properties.hibernate.generate_statistics=true",
								"logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=OFF")
						.and(properties)
						.applyTo(app)).run();
		reads = context.getBean(ReadMeasurements.class);
		writes = context.getBean(MeasurementRepository.class);
		probes = context.getBean(MeasurementReadProbeRepository.class);
	}

	@BeforeEach
	void selectOwnedRows() {
		prefix = "r61" + UUID.randomUUID().toString().replace("-", "");
	}

	@AfterEach
	void cleanOwnedRows() {
		if (largeFixture && database.isDisposable()) {
			// This is the final case. The root fixture disposes the complete server/database.
			return;
		}
		for (var ids = probes.ownedIds(prefix, prefix + "~"); !ids.isEmpty();
				ids = probes.ownedIds(prefix, prefix + "~")) {
			// Select only this test's indexed keys; deleting by primary key avoids repeated table scans.
			probes.deleteOwnedIds(ids);
		}
		context.getBean(IdentityConstraintProbeRepository.class).deleteMqttIdentities(prefix + "%");
	}

	@AfterAll
	void stop() {
		if (context != null) {
			context.close();
		}
		if (database != null) {
			database.close();
		}
	}

	@Test
	void testLatestUsesMeasuredTimeAndRetainsCaseSnapshotAndCredentialIndependentHistory() {
		var upper = sample(prefix + "Room", 20).toBuilder().stationName("new-label").build();
		var lower = sample(prefix + "room", 10);
		writes.store(upper);
		writes.store(lower);
		writes.store(sample(upper.deviceId(), 1).toBuilder().stationName("late-label")
				.receivedAt(upper.receivedAt().plusSeconds(1000)).build());
		assertEquals(upper, reads.latest(upper.deviceId()));
		assertEquals(lower, reads.latest(lower.deviceId()));
		var page = reads.sources(prefix);
		assertEquals(List.of(upper, lower), page.sources().stream()
				.filter(row -> row.deviceId().startsWith(prefix)).toList());
		assertNull(page.nextAfter());
		assertThrows(MeasurementSourceNotFoundException.class, () -> reads.latest(prefix + "ROOM"));
		var identities = context.getBean(MqttIdentityRepository.class);
		var device = identities.save(new MqttIdentity(null, upper.deviceId(), new PasswordHash(
				"{bcrypt}$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"),
				false, MqttIdentity.Kind.DEVICE, upper.deviceId()));
		assertNotNull(device.id());
		context.getBean(IdentityConstraintProbeRepository.class).deleteMqttIdentities(prefix + "%");
		assertEquals(upper, reads.latest(upper.deviceId()));
		assertEquals(upper, writes.find(upper.deviceId(), upper.measuredAt()).orElseThrow());
	}

	@Test
	void testSourceKeysetUsesBinaryOrderingAndOneQueryForMoreThanOnePage() {
		for (int index = 0; index < 105; index++) {
			writes.store(sample(prefix + String.format("%03d", index), index));
		}
		var page = bounded(() -> reads.sources(prefix), 1);
		assertEquals(100, page.sources().size());
		assertEquals(prefix + "099", page.nextAfter());
		var next = bounded(() -> reads.sources(page.nextAfter()), 1);
		assertEquals(5, next.sources().stream().filter(row -> row.deviceId().startsWith(prefix)).count());
		assertNull(next.nextAfter());
	}

	@Test
	void testRangeIsHalfOpenPagedAndLateInsertsDoNotRepeatPassedKeys() {
		for (int index = 0; index < 103; index++) {
			writes.store(sample(prefix, index * 2));
		}
		var window = new MeasurementWindow(prefix, START.plusSeconds(2), START.plusSeconds(204));
		var first = bounded(() -> reads.history(window, null), 2);
		assertEquals(100, first.measurements().size());
		assertEquals(START.plusSeconds(2), first.measurements().getFirst().measuredAt());
		assertEquals(START.plusSeconds(200), first.nextCursor().after());
		writes.store(sample(prefix, 3)); // Before cursor: visible only when the range is reloaded.
		writes.store(sample(prefix, 201)); // After cursor: included on the next page.
		var next = reads.history(window, first.nextCursor());
		assertEquals(List.of(START.plusSeconds(201), START.plusSeconds(202)),
				next.measurements().stream().map(Measurement::measuredAt).toList());
		assertNull(next.nextCursor());
		assertFalse(next.measurements().stream().anyMatch(first.measurements()::contains));
		assertEquals(105, context.getBean(MeasurementConstraintProbeRepository.class).countOwnedMeasurements(prefix + "%"));
	}

	@Test
	void testSubsecondBoundsEmptyWindowAndMissingSourceAreDistinct() {
		writes.store(sample(prefix, 0));
		writes.store(sample(prefix, 1));
		var fractional = new MeasurementWindow(prefix, START.plusNanos(1), START.plusSeconds(1).plusNanos(1));
		assertEquals(List.of(sample(prefix, 1)), reads.history(fractional, null).measurements());
		assertTrue(bounded(() -> reads.history(
				new MeasurementWindow(prefix, START.plusSeconds(2), START.plusSeconds(3)), null), 3).measurements().isEmpty());
		assertThrows(MeasurementSourceNotFoundException.class, () -> reads.history(
				new MeasurementWindow(prefix + "missing", START, START.plusSeconds(1)), null));
	}

	@Test
	void testUtcReadingIgnoresJvmTimezoneAndDoesNotReapplyAdmissionPolicy() {
		var previous = TimeZone.getDefault();
		var old = sample(prefix, 0);
		writes.store(old);
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"));
			context.close();
			open("spring.datasource.hikari.maximum-pool-size=1",
					"spring.jpa.properties.hibernate.jdbc.time_zone=Pacific/Honolulu",
					"measurement.earliest-timestamp=2026-01-01T00:00:00Z");
			context.getBean(MeasurementConstraintProbeRepository.class).setSessionTimeZone("+09:00");
			assertEquals(old, reads.latest(prefix));
			assertEquals(List.of(old), reads.history(
					new MeasurementWindow(prefix, START, START.plusSeconds(1)), null).measurements());
			assertThrows(InvalidMeasurementTimeException.class, () -> writes.store(sample(prefix, 1)));
		} finally {
			TimeZone.setDefault(previous);
			context.close();
			open();
		}
	}

	@Test
	void testExclusiveUpperStorageBoundaryDoesNotBindYearTenThousand() {
		var maximum = Instant.ofEpochSecond(253402300799L);
		var last = sample(prefix, 0).toBuilder().measuredAt(maximum).receivedAt(maximum.plusMillis(999)).build();
		writes.store(last);
		assertEquals(List.of(last), reads.history(
				new MeasurementWindow(prefix, maximum, maximum.plusSeconds(1)), null).measurements());
		assertTrue(reads.history(new MeasurementWindow(prefix, maximum.plusNanos(1), maximum.plusSeconds(1)),
				null).measurements().isEmpty());
	}

	@Test
	void testBudgetProbeAndPageShareSnapshotDespiteConcurrentCommittedInsert() throws Exception {
		writes.store(sample(prefix, 0));
		var actual = context.getBean(SpringDataMeasurementRepository.class);
		var intercepted = mock(SpringDataMeasurementRepository.class, delegatesTo(actual));
		try (var executor = Executors.newSingleThreadExecutor()) {
			doAnswer(invocation -> {
				long count = actual.boundedSampleCount(invocation.getArgument(0), invocation.getArgument(1),
						invocation.getArgument(2), invocation.getArgument(3));
				executor.submit(() -> writes.store(sample(prefix, 1))).get(10, TimeUnit.SECONDS);
				return count;
			}).when(intercepted).boundedSampleCount(anyString(), anyString(), anyString(), anyInt());
			var reader = new ReadMeasurements(new JpaMeasurementReadRepositoryAdapter(intercepted,
					context.getBean(PlatformTransactionManager.class)));
			var window = new MeasurementWindow(prefix, START, START.plusSeconds(2));
			assertEquals(List.of(sample(prefix, 0)), reader.history(window, null).measurements());
			assertEquals(List.of(sample(prefix, 0), sample(prefix, 1)), reads.history(window, null).measurements());
		}
	}

	@Test
	void testUnavailablePoolIsStorageFailureNotAnEmptySuccessAndCanRecover() {
		context.getBean(com.zaxxer.hikari.HikariDataSource.class).close();
		try {
			assertEquals(MeasurementReadException.Reason.STORAGE,
					assertThrows(MeasurementReadException.class, () -> reads.sources(null)).getReason());
			assertThrows(MeasurementReadException.class, () -> reads.latest(prefix));
			assertThrows(MeasurementReadException.class,
					() -> reads.history(new MeasurementWindow(prefix, START, START.plusSeconds(1)), null));
		} finally {
			context.close();
			open();
		}
		writes.store(sample(prefix, 0));
		assertEquals(sample(prefix, 0), reads.latest(prefix));
	}

	@Test
	@Order(Integer.MAX_VALUE)
	void testMillionRowQueryPlansBudgetsAndObservedTimings() {
		largeFixture = true;
		for (int offset = 0; offset < 1_000_000; offset += 10_000) {
			probes.seedBatch(prefix, offset);
		}
		long total = 0;
		for (int index = 0; index < 20; index++) {
			total += probes.countSource(prefix + String.format("%02d", index));
		}
		assertEquals(1_000_000, total);
		var accepted = new MeasurementWindow(prefix + "00", START, START.plusSeconds(200_000));
		var rejected = new MeasurementWindow(prefix + "00", START, START.plusSeconds(200_001));
		long first = System.nanoTime();
		assertEquals(100, bounded(() -> reads.history(accepted, null), 2).measurements().size());
		System.out.println("READ61 initial history-200000 ms="
				+ TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - first) + " (DB caches not flushed)");
		assertThrows(MeasurementWindowLimitException.class, () -> reads.history(rejected, null));
		var historyPlan = probes.explainHistory(prefix + "00");
		var sourcePlan = probes.explainSources(prefix);
		assertTrue(historyPlan.replaceAll("\\s+", "").contains("\"key\":\"uq_measurement_device_time\""),
				"History must actually use the source/time index, not just list it as a possible key");
		assertTrue(sourcePlan.replaceAll("\\s+", "").contains("\"key\":\"uq_measurement_device_time\""),
				"Source catalog must actually use the source/time index");
		System.out.println("READ61 history plan: " + historyPlan);
		System.out.println("READ61 sources plan: " + sourcePlan);
		observe("sources", () -> reads.sources(prefix));
		observe("latest", () -> reads.latest(prefix + "00"));
		observe("history-200000", () -> reads.history(accepted, null));
	}

	private <T> T bounded(Supplier<T> operation, int maximumQueries) {
		var statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
		long before = statistics.getPrepareStatementCount();
		var result = operation.get();
		assertTrue(statistics.getPrepareStatementCount() - before <= maximumQueries, "Data call exceeded its SQL budget");
		return result;
	}

	private static void observe(String name, Supplier<?> operation) {
		var times = new ArrayList<Long>();
		for (int index = 0; index < 20; index++) {
			long before = System.nanoTime();
			operation.get();
			times.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before));
		}
		times.sort(Long::compareTo);
		System.out.println("READ61 warm " + name + " n=20 p95_ms=" + times.get(18) + " max_ms=" + times.getLast());
	}

	private static Measurement sample(String device, int seconds) {
		return MeasurementSamples.reading(device).toBuilder().measuredAt(START.plusSeconds(seconds))
				.receivedAt(START.plusSeconds(seconds + 1).plusMillis(123)).build();
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = {HttpUserEntity.class, MeasurementEntity.class})
	@EnableJpaRepositories(basePackageClasses = {SpringDataHttpUserRepository.class, SpringDataMeasurementRepository.class})
	@Import({JpaMeasurementRepositoryAdapter.class, JpaMeasurementReadRepositoryAdapter.class,
			JpaMqttIdentityRepositoryAdapter.class, MeasurementTimeConfiguration.class, MeasurementReadConfiguration.class})
	static class Configuration {
	}
}
