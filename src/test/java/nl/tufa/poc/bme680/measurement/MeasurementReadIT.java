package nl.tufa.poc.bme680.measurement;

import static nl.tufa.poc.bme680.measurement.MeasurementSamples.persisted;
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
import java.time.Duration;
import java.math.BigDecimal;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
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
import nl.tufa.poc.bme680.measurement.application.MeasurementAggregationLimitException;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementMetric;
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
		assertEquals(persisted(upper), reads.latest(upper.deviceId()));
		assertEquals(persisted(lower), reads.latest(lower.deviceId()));
		var page = reads.sources(prefix);
		assertEquals(List.of(persisted(upper), persisted(lower)), page.sources().stream()
				.filter(row -> row.deviceId().startsWith(prefix)).toList());
		assertNull(page.nextAfter());
		assertThrows(MeasurementSourceNotFoundException.class, () -> reads.latest(prefix + "ROOM"));
		var identities = context.getBean(MqttIdentityRepository.class);
		var device = identities.save(new MqttIdentity(null, upper.deviceId(), new PasswordHash(
				"{bcrypt}$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"),
				false, MqttIdentity.Kind.DEVICE, upper.deviceId()));
		assertNotNull(device.id());
		context.getBean(IdentityConstraintProbeRepository.class).deleteMqttIdentities(prefix + "%");
		assertEquals(persisted(upper), reads.latest(upper.deviceId()));
		assertEquals(persisted(upper), writes.find(upper.deviceId(), upper.measuredAt()).orElseThrow());
	}

	@Test
	void testSourceKeysetUsesBinaryOrderingAndOneQueryForMoreThanOnePage() {
		for (int index = 0; index < 30; index++) {
			writes.store(sample(prefix + String.format("%03d", index), index));
		}
		var page = bounded(() -> reads.sources(prefix), 1);
		assertEquals(25, page.sources().size());
		assertEquals(prefix + "024", page.nextAfter());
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
		assertEquals(List.of(persisted(sample(prefix, 1))), reads.history(fractional, null).measurements());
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
			assertEquals(persisted(old), reads.latest(prefix));
			assertEquals(List.of(persisted(old)), reads.history(
					new MeasurementWindow(prefix, START, START.plusSeconds(1)), null).measurements());
			assertEquals(old.temperature(), reads.periods(new MeasurementWindow(prefix, START, START.plusSeconds(1)),
					MeasurementBucketPeriod.DAY, Duration.ofMinutes(5)).buckets().getFirst()
					.statistics().get(MeasurementMetric.TEMPERATURE).average());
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
		assertEquals(List.of(persisted(last)), reads.history(
				new MeasurementWindow(prefix, maximum, maximum.plusSeconds(1)), null).measurements());
		assertTrue(reads.history(new MeasurementWindow(prefix, maximum.plusNanos(1), maximum.plusSeconds(1)),
				null).measurements().isEmpty());
		for (var period : List.of(MeasurementBucketPeriod.MINUTE, MeasurementBucketPeriod.HOUR,
				MeasurementBucketPeriod.DAY, MeasurementBucketPeriod.WEEK, MeasurementBucketPeriod.MONTH,
				MeasurementBucketPeriod.QUARTER, MeasurementBucketPeriod.YEAR)) {
			assertEquals(1, reads.periods(new MeasurementWindow(prefix, maximum, maximum.plusSeconds(1)),
					period, Duration.ofMinutes(5)).buckets().getFirst().count());
		}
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
				executor.submit(() -> writes.store(sample(prefix, (int) count))).get(10, TimeUnit.SECONDS);
				return count;
			}).when(intercepted).boundedSampleCount(anyString(), anyString(), anyString(), anyInt());
			var reader = new ReadMeasurements(new JpaMeasurementReadRepositoryAdapter(intercepted,
					context.getBean(PlatformTransactionManager.class), context.getBean(jakarta.persistence.EntityManager.class)));
			var window = new MeasurementWindow(prefix, START, START.plusSeconds(3));
			assertEquals(List.of(persisted(sample(prefix, 0))), reader.history(window, null).measurements());
			assertEquals(List.of(persisted(sample(prefix, 0)), persisted(sample(prefix, 1))), reads.history(window, null).measurements());
			assertEquals(2, reader.periods(window, MeasurementBucketPeriod.MINUTE, Duration.ofMinutes(5))
					.buckets().getFirst().count());
			assertEquals(3, reads.periods(window, MeasurementBucketPeriod.MINUTE, Duration.ofMinutes(5))
					.buckets().getFirst().count());
		}
	}

	@Test
	void testMinuteStatisticsUseExactSumsSampleCountsAndFinalHalfEvenRounding() {
		writes.store(temperature(sample(prefix, 0), "0.000001"));
		writes.store(temperature(sample(prefix, 1), "0"));
		writes.store(temperature(sample(prefix, 60), "0.000003"));
		writes.store(temperature(sample(prefix, 61), "0"));
		var result = bounded(() -> reads.periods(new MeasurementWindow(prefix, START, START.plusSeconds(120)),
				MeasurementBucketPeriod.MINUTE, Duration.ofMinutes(5)), 3);
		var first = result.buckets().getFirst().statistics().get(MeasurementMetric.TEMPERATURE);
		var last = result.buckets().getLast().statistics().get(MeasurementMetric.TEMPERATURE);
		assertEquals(new BigDecimal("0.000000"), first.average());
		assertEquals(new BigDecimal("0.000002"), last.average());
		assertEquals(new BigDecimal("0.000001"), first.combine(last).average());
		assertEquals(4, first.combine(last).count());
		for (var metric : MeasurementMetric.values()) {
			assertEquals(2, result.buckets().getFirst().statistics().get(metric).count());
		}
		var maximum = "99999999999999.999999";
		writes.store(temperature(sample(prefix + "max", 0), maximum));
		writes.store(temperature(sample(prefix + "max", 1), maximum));
		var large = reads.periods(new MeasurementWindow(prefix + "max", START, START.plusSeconds(2)),
				MeasurementBucketPeriod.MINUTE, Duration.ofMinutes(5)).buckets().getFirst()
				.statistics().get(MeasurementMetric.TEMPERATURE);
		assertEquals(new BigDecimal(maximum), large.average());
		assertEquals(new BigDecimal("199999999999999.999998"), large.sum());
	}

	@Test
	void testSparseAndEmptyBucketsRetainGapsExtremaAndPartialBoundaries() {
		writes.store(temperature(sample(prefix, 0), "10"));
		writes.store(temperature(sample(prefix, 400), "50"));
		writes.store(temperature(sample(prefix, 3600), "0"));
		var result = reads.periods(new MeasurementWindow(prefix, START, START.plusSeconds(10800)),
				MeasurementBucketPeriod.HOUR, Duration.ofMinutes(5));
		assertEquals(3, result.buckets().size());
		assertTrue(result.buckets().getFirst().gapWithin());
		assertTrue(result.buckets().get(1).gapBefore());
		assertEquals(new BigDecimal("50.000000"), result.buckets().getFirst()
				.statistics().get(MeasurementMetric.TEMPERATURE).maximum());
		assertEquals(0, result.buckets().getLast().count());
		assertNull(result.buckets().getLast().first());
		assertNull(result.buckets().getLast().statistics().get(MeasurementMetric.HUMIDITY).average());
		var clipped = reads.periods(new MeasurementWindow(prefix, START.plusSeconds(1), START.plusSeconds(3661)),
				MeasurementBucketPeriod.HOUR, Duration.ofMinutes(5));
		assertTrue(clipped.buckets().getFirst().span().partial());
		assertTrue(clipped.buckets().getLast().span().partial());
		assertEquals(1, clipped.buckets().getFirst().count());
		var empty = bounded(() -> reads.periods(new MeasurementWindow(prefix, START.plusSeconds(10800),
				START.plusSeconds(14400)), MeasurementBucketPeriod.HOUR, Duration.ofMinutes(5)), 3);
		assertEquals(0, empty.buckets().getFirst().count());
		assertThrows(MeasurementSourceNotFoundException.class, () -> reads.periods(
				new MeasurementWindow(prefix + "missing", START, START.plusSeconds(60)),
				MeasurementBucketPeriod.MINUTE, Duration.ofMinutes(5)));
	}

	@Test
	void testCalendarAggregationMatchesDstIsoWeeksMonthsQuartersAndLeapYear() {
		var spring = new MeasurementWindow(prefix, Instant.parse("2026-03-28T23:00:00Z"),
				Instant.parse("2026-03-29T22:00:00Z"));
		writes.store(at(prefix, spring.from()));
		writes.store(at(prefix, spring.to().minusSeconds(1)));
		writes.store(at(prefix, spring.to()));
		assertEquals(2, reads.periods(spring, MeasurementBucketPeriod.DAY, Duration.ofMinutes(5))
				.buckets().getFirst().count());
		var fall = new MeasurementWindow(prefix, Instant.parse("2026-10-24T22:00:00Z"),
				Instant.parse("2026-10-25T23:00:00Z"));
		writes.store(at(prefix, Instant.parse("2026-10-25T00:30:00Z")));
		writes.store(at(prefix, Instant.parse("2026-10-25T01:30:00Z")));
		var hours = reads.periods(fall, MeasurementBucketPeriod.HOUR, Duration.ofMinutes(5));
		assertEquals(25, hours.buckets().size());
		assertEquals(1, hours.buckets().get(2).count());
		assertEquals(1, hours.buckets().get(3).count());
		assertEquals(2, reads.periods(fall, MeasurementBucketPeriod.DAY, Duration.ofMinutes(5))
				.buckets().getFirst().count());
		writes.store(at(prefix, Instant.parse("2024-02-29T12:00:00Z")));
		writes.store(at(prefix, Instant.parse("2024-12-30T00:00:00Z")));
		writes.store(at(prefix, Instant.parse("2025-01-01T00:00:00Z")));
		var leap = new MeasurementWindow(prefix, Instant.parse("2023-12-31T23:00:00Z"),
				Instant.parse("2024-12-31T23:00:00Z"));
		for (var period : List.of(MeasurementBucketPeriod.MONTH, MeasurementBucketPeriod.QUARTER, MeasurementBucketPeriod.YEAR)) {
			assertEquals(2, reads.periods(leap, period, Duration.ofMinutes(5))
					.buckets().stream().mapToLong(bucket -> bucket.count()).sum());
		}
		var week = new MeasurementWindow(prefix, Instant.parse("2024-12-29T23:00:00Z"),
				Instant.parse("2025-01-05T23:00:00Z"));
		assertEquals(2, reads.periods(week, MeasurementBucketPeriod.WEEK, Duration.ofMinutes(5)).buckets().getFirst().count());
		var transitions = new MeasurementWindow(prefix, Instant.parse("2025-03-29T00:00:00Z"),
				Instant.parse("2026-03-30T00:00:00Z"));
		assertEquals(3, reads.periods(transitions, MeasurementBucketPeriod.DAY, Duration.ofMinutes(5))
				.buckets().stream().mapToLong(bucket -> bucket.count()).sum());
	}

	@Test
	void testSeriesChoosesRawOnlyWhenEntireRangeFitsAndPreservesDownsampledOutlier() {
		for (int index = 0; index < 600; index++) {
			writes.store(sample(prefix, index));
		}
		var window = new MeasurementWindow(prefix, START, START.plusSeconds(601));
		var raw = bounded(() -> reads.series(window, Duration.ofMinutes(5)), 2);
		assertEquals(MeasurementBucketPeriod.RAW, raw.resolution());
		assertEquals(600, raw.samples().size());
		var rawView = bounded(() -> reads.historyView(window, null, Duration.ofMinutes(5)), 2);
		assertEquals(raw, rawView.series());
		assertEquals(100, rawView.history().measurements().size());
		writes.store(temperature(sample(prefix, 600), "9999"));
		var downsampled = bounded(() -> reads.series(window, Duration.ofMinutes(5)), 3);
		assertEquals(MeasurementBucketPeriod.MINUTE, downsampled.resolution());
		assertTrue(downsampled.samples().isEmpty());
		assertEquals(601, downsampled.buckets().stream().mapToLong(bucket -> bucket.count()).sum());
		assertEquals(new BigDecimal("9999.000000"), downsampled.buckets().getLast()
				.statistics().get(MeasurementMetric.TEMPERATURE).maximum());
		var view = bounded(() -> reads.historyView(window, null, Duration.ofMinutes(5)), 3);
		assertEquals(downsampled, view.series());
		assertEquals(100, view.history().measurements().size());
		var next = bounded(() -> reads.historyView(window, view.history().nextCursor(), Duration.ofMinutes(5)), 3);
		assertEquals(downsampled, next.series());
		assertEquals(START.plusSeconds(100), next.history().measurements().getFirst().measuredAt());
	}

	@Test
	void testCombinedChartRetainsInternalGapsAndEmptyVersusMissingSource() {
		for (int index = 0; index < 601; index++) {
			writes.store(sample(prefix, index * 2));
		}
		var window = new MeasurementWindow(prefix, START, START.plusSeconds(1202));
		var combined = bounded(() -> reads.historyView(window, null, Duration.ofSeconds(1)), 3);
		assertEquals(reads.series(window, Duration.ofSeconds(1)), combined.series());
		assertTrue(combined.series().buckets().stream().anyMatch(bucket -> bucket.gapWithin()));
		var empty = bounded(() -> reads.historyView(
				new MeasurementWindow(prefix, START.plusSeconds(2000), START.plusSeconds(3000)), null, Duration.ofMinutes(5)), 2);
		assertTrue(empty.series().samples().isEmpty());
		assertTrue(empty.history().measurements().isEmpty());
		assertThrows(MeasurementSourceNotFoundException.class, () -> reads.historyView(
				new MeasurementWindow(prefix + "unknown", START, START.plusSeconds(1)), null, Duration.ofMinutes(5)));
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
			assertThrows(MeasurementReadException.class,
					() -> reads.series(new MeasurementWindow(prefix, START, START.plusSeconds(1)), Duration.ofMinutes(5)));
		} finally {
			context.close();
			open();
		}
		writes.store(sample(prefix, 0));
		assertEquals(persisted(sample(prefix, 0)), reads.latest(prefix));
	}

	@Test
	@Order(Integer.MAX_VALUE)
	void testMillionRowQueryPlansAndBudgets() throws Exception {
		largeFixture = true;
		// Smaller fixture statements share the unchanged two-second SQL deadline.
		// Keep the full million-row dataset and all read/query budgets unchanged.
		for (int offset = 0; offset < 1_000_000; offset += 250) {
			probes.seedBatch(prefix, offset);
		}
		long total = 0;
		for (int index = 0; index < 20; index++) {
			total += probes.countSource(prefix + String.format("%02d", index));
		}
		assertEquals(1_000_000, total);
		var accepted = new MeasurementWindow(prefix + "00", START, START.plusSeconds(200_000));
		var rejected = new MeasurementWindow(prefix + "00", START, START.plusSeconds(200_001));
		assertEquals(100, bounded(() -> reads.history(accepted, null), 2).measurements().size());
		assertThrows(MeasurementWindowLimitException.class, () -> reads.history(rejected, null));
		var aggregationWindow = new MeasurementWindow(prefix + "00", START, START.plusSeconds(50_000));
		for (int samples : List.of(50_001, 200_000, 200_001)) {
			var tooLarge = new MeasurementWindow(prefix + "00", START, START.plusSeconds(samples));
			var statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
			long before = statistics.getPrepareStatementCount();
			assertThrows(MeasurementAggregationLimitException.class, () -> reads.series(tooLarge, Duration.ofMinutes(5)));
			assertEquals(1, statistics.getPrepareStatementCount() - before, "Reject before aggregate SQL");
			before = statistics.getPrepareStatementCount();
			assertThrows(MeasurementAggregationLimitException.class,
					() -> reads.periods(tooLarge, MeasurementBucketPeriod.DAY, Duration.ofMinutes(5)));
			assertEquals(1, statistics.getPrepareStatementCount() - before, "Reject before aggregate SQL");
			before = statistics.getPrepareStatementCount();
			assertThrows(MeasurementAggregationLimitException.class,
					() -> reads.historyView(tooLarge, null, Duration.ofMinutes(5)));
			assertEquals(1, statistics.getPrepareStatementCount() - before, "Combined view must reject before chart/table SQL");
		}
		var aggregationPlan = probes.explainAggregation(prefix + "00",
				"2025-01-01 00:00:00", "2025-01-01 13:53:20", 300, 0,
				"2025-01-01 13:53:20", "2025-01-01 13:53:20", "2025-01-01 13:53:20",
				3600, 3600, 3600, 3600);
		assertTrue(aggregationPlan.replaceAll("\\s+", "").contains("\"key\":\"uq_measurement_device_time\""),
				"Aggregation must actually use the source/time index");
		var aggregated = bounded(() -> reads.series(aggregationWindow, Duration.ofMinutes(5)), 3);
		assertTrue(aggregated.buckets().size() <= 600);
		assertEquals(50_000, aggregated.buckets().stream().mapToLong(bucket -> bucket.count()).sum());
		assertTrue(aggregated.buckets().stream().noneMatch(bucket -> bucket.gapWithin()));
		var combined = bounded(() -> reads.historyView(aggregationWindow, null, Duration.ofMinutes(5)), 3);
		assertEquals(aggregated, combined.series());
		assertEquals(100, combined.history().measurements().size());
		assertTrue(probes.explainChart(prefix + "00",
				"2025-01-01 00:00:00", "2025-01-01 13:53:20", 300, 0,
				"2025-01-01 13:53:20", "2025-01-01 13:53:20", "2025-01-01 13:53:20",
				3600, 3600, 3600, 3600, 300).replaceAll("\\s+", "")
				.contains("\"key\":\"uq_measurement_device_time\""));
		var periods = bounded(() -> reads.periods(aggregationWindow, MeasurementBucketPeriod.DAY, Duration.ofMinutes(5)), 3);
		assertEquals(50_000, periods.buckets().stream().mapToLong(bucket -> bucket.count()).sum());
		var historyPlan = probes.explainHistory(prefix + "00");
		var sourcePlan = probes.explainSources(prefix);
		assertTrue(historyPlan.replaceAll("\\s+", "").contains("\"key\":\"uq_measurement_device_time\""),
				"History must actually use the source/time index, not just list it as a possible key");
		assertTrue(sourcePlan.replaceAll("\\s+", "").contains("\"key\":\"uq_measurement_device_time\""),
				"Source catalog must actually use the source/time index");
		verifyReferenceTimingsAndMixedOperations(aggregationWindow,
				Map.of("history", historyPlan.replace(prefix, "fixture"),
						"sources", sourcePlan.replace(prefix, "fixture"),
						"series50000", aggregationPlan.replace(prefix, "fixture")));
	}

	private void verifyReferenceTimingsAndMixedOperations(MeasurementWindow aggregationWindow, Map<String, String> plans) throws Exception {
		var statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
		var evidence = new DashboardQueryEvidence(statistics::getPrepareStatementCount);
		var raw = new MeasurementWindow(prefix + "00", START, START.plusSeconds(600));
		var history = new MeasurementWindow(prefix + "00", START, START.plusSeconds(200_000));
		var periods = new MeasurementWindow(prefix + "00", START, START.plusSeconds(36_000));
		var gap = Duration.ofMinutes(5);
		evidence.serial("sources", 1, () -> assertEquals(20, reads.sources(prefix).sources().size()));
		evidence.serial("latest", 1, () -> assertEquals(prefix + "00", reads.latest(prefix + "00").deviceId()));
		evidence.serial("history200000", 2, () -> assertEquals(100, reads.history(history, null).measurements().size()));
		evidence.serial("raw600", 2, () -> assertEquals(600, reads.series(raw, gap).samples().size()));
		evidence.serial("series50000", 3, () -> assertEquals(50_000,
				reads.series(aggregationWindow, gap).buckets().stream().mapToLong(bucket -> bucket.count()).sum()));
		evidence.serial("periods600", 3, () -> assertEquals(600,
				reads.periods(periods, MeasurementBucketPeriod.MINUTE, gap).buckets().size()));
		var identities = context.getBean(MqttIdentityRepository.class);
		var identity = identities.save(new MqttIdentity(null, prefix + "probe", new PasswordHash(
				"{bcrypt}$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"),
				true, MqttIdentity.Kind.DEVICE, prefix + "probe"));
		var writer = new StoreMeasurement(writes);
		var writeIndex = new AtomicInteger();
		Runnable write = () -> assertEquals(MeasurementRepository.StoreResult.STORED,
				writer.store(sample(prefix + "writer", writeIndex.incrementAndGet())));
		Runnable identityLookup = () -> assertTrue(identities.findByUsername(identity.username()).orElseThrow().enabled());
		evidence.serial("normalStore", null, write);
		evidence.serial("identityLookup", null, identityLookup);
		verifyReadSaturationDoesNotQueueOrBlockIndependentOperations(write, identityLookup, aggregationWindow);
		var timings = new java.util.LinkedHashMap<String, List<Long>>();
		for (String name : List.of("series50000", "periods600", "normalStore", "identityLookup")) {
			timings.put(name, new ArrayList<>());
		}
		try (var executor = Executors.newFixedThreadPool(4)) {
			for (int round = 0; round < DashboardQueryEvidence.OBSERVATIONS; round++) {
				var ready = new CountDownLatch(4);
				var start = new CountDownLatch(1);
				var series = executor.submit(() -> alongside(ready, start, () -> reads.series(aggregationWindow, gap)));
				var period = executor.submit(() -> alongside(ready, start,
						() -> reads.periods(periods, MeasurementBucketPeriod.MINUTE, gap)));
				var store = executor.submit(() -> alongside(ready, start, write));
				var lookup = executor.submit(() -> alongside(ready, start, identityLookup));
				try {
					assertTrue(ready.await(10, TimeUnit.SECONDS));
				} finally {
					start.countDown();
				}
				timings.get("series50000").add(series.get(20, TimeUnit.SECONDS));
				timings.get("periods600").add(period.get(20, TimeUnit.SECONDS));
				timings.get("normalStore").add(store.get(20, TimeUnit.SECONDS));
				timings.get("identityLookup").add(lookup.get(20, TimeUnit.SECONDS));
			}
		}
		timings.forEach(evidence::mixed);
		var observedPlans = new java.util.LinkedHashMap<>(plans);
		var periodPlan = probes.explainAggregation(prefix + "00",
				"2025-01-01 00:00:00", "2025-01-01 10:00:00", 60, 0,
				"2025-01-01 10:00:00", "2025-01-01 10:00:00", "2025-01-01 10:00:00",
				3600, 3600, 3600, 3600);
		assertTrue(periodPlan.replaceAll("\\s+", "").contains("\"key\":\"uq_measurement_device_time\""));
		observedPlans.put("periods600", periodPlan.replace(prefix, "fixture"));
		evidence.write(Map.of("rows", 1_000_000, "sources", 20, "largestSourceRows", 200_001,
				"aggregationSamples", 50_000, "explicitMinuteBuckets", 600,
				"concurrentReadLimit", 2, "hikariMaximumPoolSize",
				context.getBean(com.zaxxer.hikari.HikariDataSource.class).getMaximumPoolSize(),
				"plans", observedPlans,
				"admissionProof", "Two open real read transactions; third read rejected before SQL; store and identity lookup completed before release"));
	}

	private void verifyReadSaturationDoesNotQueueOrBlockIndependentOperations(Runnable write, Runnable identityLookup,
			MeasurementWindow window) throws Exception {
		var actual = context.getBean(SpringDataMeasurementRepository.class);
		var intercepted = mock(SpringDataMeasurementRepository.class, delegatesTo(actual));
		var entered = new CountDownLatch(2);
		var release = new CountDownLatch(1);
		doAnswer(invocation -> {
			long count = actual.boundedSampleCount(invocation.getArgument(0), invocation.getArgument(1),
					invocation.getArgument(2), invocation.getArgument(3));
			entered.countDown();
			assertTrue(release.await(10, TimeUnit.SECONDS));
			return count;
		}).when(intercepted).boundedSampleCount(anyString(), anyString(), anyString(), anyInt());
		var reader = new ReadMeasurements(new JpaMeasurementReadRepositoryAdapter(intercepted,
				context.getBean(PlatformTransactionManager.class), context.getBean(jakarta.persistence.EntityManager.class)));
		try (var executor = Executors.newFixedThreadPool(4)) {
			var first = executor.submit(() -> reader.series(window, Duration.ofMinutes(5)));
			var second = executor.submit(() -> reader.series(window, Duration.ofMinutes(5)));
			try {
				assertTrue(entered.await(10, TimeUnit.SECONDS));
				var statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
				long before = statistics.getPrepareStatementCount();
				assertEquals(MeasurementReadException.Reason.CAPACITY,
						assertThrows(MeasurementReadException.class, () -> reader.sources(prefix)).getReason());
				assertEquals(before, statistics.getPrepareStatementCount(), "Third read must not execute SQL");
				var store = executor.submit(write);
				var identity = executor.submit(identityLookup);
				store.get(10, TimeUnit.SECONDS);
				identity.get(10, TimeUnit.SECONDS);
			} finally {
				release.countDown();
			}
			assertEquals(50_000, first.get(10, TimeUnit.SECONDS).buckets().stream().mapToLong(bucket -> bucket.count()).sum());
			assertEquals(50_000, second.get(10, TimeUnit.SECONDS).buckets().stream().mapToLong(bucket -> bucket.count()).sum());
		}
	}

	private static long alongside(CountDownLatch ready, CountDownLatch start, Runnable operation) throws InterruptedException {
		ready.countDown();
		assertTrue(start.await(10, TimeUnit.SECONDS));
		return DashboardQueryEvidence.time(operation);
	}

	private <T> T bounded(Supplier<T> operation, int maximumQueries) {
		var statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
		long before = statistics.getPrepareStatementCount();
		var result = operation.get();
		assertTrue(statistics.getPrepareStatementCount() - before <= maximumQueries, "Data call exceeded its SQL budget");
		return result;
	}

	private static Measurement sample(String device, int seconds) {
		return MeasurementSamples.reading(device).toBuilder().measuredAt(START.plusSeconds(seconds))
				.receivedAt(START.plusSeconds(seconds + 1).plusMillis(123)).build();
	}

	private static Measurement temperature(Measurement sample, String temperature) {
		return sample.toBuilder().temperature(new BigDecimal(temperature)).build();
	}

	private static Measurement at(String device, Instant time) {
		return sample(device, 0).toBuilder().measuredAt(time).receivedAt(time.plusSeconds(1)).build();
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
