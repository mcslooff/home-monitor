package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField.Presence;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaOverviewWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotOverview.Status;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository.StoreResult;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaSnapshotRepository;

@Timeout(120)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(DatabaseFixtureExtension.class)
class RemehaSnapshotStoreIT {
	private static final Instant NOW = Instant.parse("2026-12-29T12:00:00.123456789Z");
	private DataSource dataSource;
	private CountingJdbc jdbc;
	private JdbcRemehaSnapshotRepository repository;
	@TempDir
	static Path legacy;

	@BeforeAll
	void migrate(DatabaseFixture database) throws Exception {
		assertTrue(database.isDisposable(), "Snapshot storage checks require a disposable database");
		dataSource = database.dataSource();
		jdbc = new CountingJdbc(dataSource);
		Flyway.configure().dataSource(dataSource).target("14").load().migrate();
		jdbc.update("""
				INSERT INTO measurement (device_id,station_name,measured_at,received_at,
				temperature,humidity,air_pressure,gas_resistance,battery_voltage)
				VALUES ('snapshot-legacy','fixture','2026-12-28 10:00:00','2026-12-28 10:00:01.123',20.25,50,1013,10,4)
				""");
		jdbc.update("""
				INSERT INTO weather_observation (provider,collection_name,station_id,station_name,latitude,longitude,
				contract_version,measured_at,received_at,readings)
				VALUES ('fixture','fixture','fixture','Fixture',51,4,1,'2026-12-28 10:00:00','2026-12-28 10:00:01','{}')
				""");
		var before = legacyTables();
		assertEquals(4, database.flyway().migrate().migrationsExecuted);
		assertEquals(before, legacyTables());
		assertEquals("18", database.flyway().info().current().getVersion().getVersion());
		assertEquals(0, database.flyway().migrate().migrationsExecuted);
		try (var paths = Files.list(Path.of("src/main/resources/db/migration"))) {
			for (var migration : paths.filter(p -> !p.getFileName().toString().matches("V(15|16|17|18)__.*")).toList()) {
				Files.copy(migration, legacy.resolve(migration.getFileName()));
			}
		}
		var previous = Flyway.configure().dataSource(dataSource).locations("filesystem:" + legacy).cleanDisabled(true).load();
		previous.validate();
		assertEquals(0, previous.migrate().migrationsExecuted);
	}

	@BeforeEach
	void reset() {
		jdbc.failReads = false;
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		jdbc.queries.set(0);
		repository = new JdbcRemehaSnapshotRepository(jdbc, new DataSourceTransactionManager(dataSource));
	}

	@Test
	void testMultipleZonesExactDecimalsMetadataAndNullableSourceTimeSurviveRestart() {
		var original = RemehaSnapshotFixtures.snapshot(NOW);
		assertEquals(StoreResult.STORED, repository.store(original));
		var reopened = new JdbcRemehaSnapshotRepository(jdbc, new DataSourceTransactionManager(dataSource));
		var loaded = reopened.latest(original.sourceId()).orElseThrow();
		assertEquals(original.sourceId(), loaded.sourceId());
		assertEquals(NOW, loaded.dashboard().collectedAt());
		assertEquals(0, original.dashboard().appliances().getFirst().waterPressure().value()
				.compareTo(loaded.dashboard().appliances().getFirst().waterPressure().value()));
		assertEquals(2, loaded.dashboard().appliances().getFirst().climateZones().value().size());
		assertEquals(2, loaded.dashboard().appliances().getFirst().hotWaterZones().value().size());
		assertEquals(Presence.NULL, loaded.dashboard().appliances().getFirst().currentTimestamp().presence());
		assertEquals("FutureDhwStatus", loaded.dashboard().appliances().getFirst().hotWaterZones().value()
				.getFirst().dhwStatus().value());
		var timestamp = loaded.dashboard().appliances().get(1).currentTimestamp().value();
		assertEquals("2026-12-28T10:00:00.123456789+01:00", timestamp.source());
		assertEquals(Instant.parse("2026-12-28T09:00:00.123456789Z"), timestamp.instant());
	}

	@Test
	void testRetryIsIdempotentAcrossDecimalScaleAndConflictsNeverOverwrite() {
		var original = RemehaSnapshotFixtures.snapshot(NOW);
		assertEquals(StoreResult.STORED, repository.store(original));
		assertEquals(StoreResult.REPLAY, repository.store(original));
		byte[] before = jdbc.queryForObject("SELECT payload FROM remeha_dashboard_snapshot", byte[].class);
		var different = RemehaSnapshotFixtures.json("{\"appliances\":[]}", NOW);
		assertFailure(Reason.CONFLICT, () -> repository.store(different));
		assertArrayEquals(before, jdbc.queryForObject("SELECT payload FROM remeha_dashboard_snapshot", byte[].class));
		assertEquals(2, repository.latest(original.sourceId()).orElseThrow().dashboard().appliances().size());
		assertEquals(1, count());
		var first = RemehaSnapshotFixtures.json("{\"appliances\":[{\"applianceId\":\"fixture\",\"waterPressure\":1.2300}]}", NOW.plusSeconds(1));
		var same = RemehaSnapshotFixtures.json("{\"appliances\":[{\"waterPressure\":1.23,\"applianceId\":\"fixture\"}]}", NOW.plusSeconds(1));
		assertEquals(StoreResult.STORED, repository.store(first));
		assertEquals(StoreResult.REPLAY, repository.store(same));
	}

	@Test
	void testRollbackAndUncertainCommitAreResolvedByExplicitSameSnapshotRetry() {
		var snapshot = RemehaSnapshotFixtures.snapshot(NOW);
		var rollback = new JdbcRemehaSnapshotRepository(jdbc, failingCommit(false));
		assertFailure(Reason.STORAGE, () -> rollback.store(snapshot));
		assertEquals(0, count());
		var uncertain = new JdbcRemehaSnapshotRepository(jdbc, failingCommit(true));
		assertFailure(Reason.STORAGE, () -> uncertain.store(snapshot));
		assertEquals(1, count());
		assertEquals(StoreResult.REPLAY, repository.store(snapshot));
		assertEquals(1, count());
	}

	@Test
	void testConcurrentDuplicateCollectionsCommitOnlyOnce() throws Exception {
		var snapshot = RemehaSnapshotFixtures.snapshot(NOW);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> repository.store(snapshot));
			var second = executor.submit(() -> repository.store(snapshot));
			assertEquals(java.util.Set.of(StoreResult.STORED, StoreResult.REPLAY),
					java.util.Set.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)));
		}
		assertEquals(1, count());
	}

	@Test
	void testLatestUsesCollectionOrderAndNeverCarriesForwardMissingAppliancesOrZones() {
		repository.store(RemehaSnapshotFixtures.snapshot(NOW.plusNanos(1)));
		repository.store(RemehaSnapshotFixtures.snapshot(NOW));
		assertEquals(NOW.plusNanos(1), repository.latest("fixture-source").orElseThrow().dashboard().collectedAt());
		var partial = RemehaSnapshotFixtures.json("{\"appliances\":[{\"applianceId\":\"fixture-appliance-a\"}]}", NOW.plusNanos(2));
		repository.store(partial);
		var loaded = repository.latest("fixture-source").orElseThrow();
		assertEquals(1, loaded.dashboard().appliances().size());
		assertEquals(Presence.MISSING, loaded.dashboard().appliances().getFirst().climateZones().presence());
		var empty = RemehaSnapshotFixtures.json("{\"appliances\":[]}", NOW.plusNanos(3));
		repository.store(empty);
		assertTrue(repository.latest("fixture-source").orElseThrow().dashboard().appliances().isEmpty());
		assertTrue(repository.latest("other-source").isEmpty());
		assertTrue(repository.latest("Fixture-source").isEmpty());
	}

	@Test
	void testHistoryIsIndexedNewestFirstHalfOpenAndKeysetPagedWithoutFieldNPlusOne() {
		for (int i = 0; i < 5; i++) {
			repository.store(RemehaSnapshotFixtures.snapshot(NOW.plusNanos(i)));
		}
		jdbc.queries.set(0);
		var window = new RemehaSnapshotWindow("fixture-source", NOW.plusNanos(1), NOW.plusNanos(4), null, 2);
		var page = repository.history(window);
		assertEquals(List.of(NOW.plusNanos(3), NOW.plusNanos(2)),
				page.snapshots().stream().map(s -> s.dashboard().collectedAt()).toList());
		assertEquals(2, jdbc.queries.get());
		assertTrue(page.hasMore());
		var next = repository.history(new RemehaSnapshotWindow(window.sourceId(), window.from(), window.to(), page.nextBefore(), 2));
		assertEquals(List.of(NOW.plusNanos(1)), next.snapshots().stream().map(s -> s.dashboard().collectedAt()).toList());
		assertFalse(next.hasMore());
		var plan = jdbc.queryForList("""
				EXPLAIN SELECT collected_second,collected_nano,payload_bytes FROM remeha_dashboard_snapshot
				WHERE source_id=?
				AND (collected_second>? OR (collected_second=? AND collected_nano>=?))
				AND (collected_second<? OR (collected_second=? AND collected_nano<?))
				ORDER BY collected_second DESC,collected_nano DESC LIMIT 3
				""", "fixture-source".getBytes(java.nio.charset.StandardCharsets.US_ASCII),
				window.from().getEpochSecond(), window.from().getEpochSecond(), window.from().getNano(),
				window.to().getEpochSecond(), window.to().getEpochSecond(), window.to().getNano());
		assertEquals("PRIMARY", plan.getFirst().get("key"));
		jdbc.queries.set(0);
		var overview = repository.overview(new RemehaOverviewWindow(window.sourceId(), window.from(), window.to()));
		assertEquals(Status.COMPLETE, overview.status());
		assertEquals(List.of(NOW.plusNanos(3), NOW.plusNanos(2), NOW.plusNanos(1)),
				overview.snapshots().stream().map(s -> s.dashboard().collectedAt()).toList());
		assertEquals(2, jdbc.queries.get());
	}

	@Test
	void testHistoryByteBudgetMayReturnShorterPageWithAContinuation() {
		String text = "x".repeat(3900);
		var appliances = new ArrayList<String>();
		for (int i = 0; i < 32; i++) {
			appliances.add("{\"applianceId\":\"fixture-" + i + "\","
					+ "\"houseName\":\"" + text + "\",\"errorStatus\":\"" + text + "\","
					+ "\"applianceConnectionStatus\":\"" + text + "\",\"applianceType\":\"" + text + "\","
					+ "\"pairingStatus\":\"" + text + "\",\"activeThermalMode\":\"" + text + "\","
					+ "\"operatingMode\":\"" + text + "\",\"autoFillingMode\":\"" + text + "\"}");
		}
		String json = "{\"appliances\":[" + String.join(",", appliances) + "]}";
		for (int i = 0; i < 10; i++) {
			repository.store(RemehaSnapshotFixtures.json(json, NOW.plusSeconds(i)));
		}
		var page = repository.history(new RemehaSnapshotWindow("fixture-source", NOW, NOW.plusSeconds(20), null, 20));
		assertTrue(page.hasMore());
		assertTrue(page.snapshots().size() < 10);
		long rowBytes = jdbc.queryForObject("SELECT MAX(payload_bytes) FROM remeha_dashboard_snapshot", Long.class);
		assertTrue(rowBytes * page.snapshots().size() <= JdbcRemehaSnapshotRepository.MAX_PAGE_BYTES);
		jdbc.queries.set(0);
		var overview = repository.overview(new RemehaOverviewWindow("fixture-source", NOW, NOW.plusSeconds(20)));
		assertEquals(Status.BYTE_LIMIT, overview.status());
		assertTrue(overview.snapshots().isEmpty());
		assertEquals(1, jdbc.queries.get(), "An over-budget overview must not read any payload batch");
	}

	@Test
	void testOverviewAtRowBudgetIsCompleteAndOneMoreRowRefusesBeforePayloadReads() {
		for (int i = 0; i < RemehaOverviewWindow.MAX_SNAPSHOTS; i++) {
			repository.store(RemehaSnapshotFixtures.json("{\"appliances\":[{\"applianceId\":\"fixture\",\"waterPressure\":1.8}]}",
					NOW.plusSeconds(i)));
		}
		var window = new RemehaOverviewWindow("fixture-source", NOW, NOW.plusSeconds(2000));
		jdbc.queries.set(0);
		long started = System.nanoTime();
		var overview = repository.overview(window);
		System.out.println("Exact 1536-snapshot overview read ms: " + (System.nanoTime() - started) / 1_000_000);
		assertEquals(Status.COMPLETE, overview.status());
		assertEquals(RemehaOverviewWindow.MAX_SNAPSHOTS, overview.snapshots().size());
		assertEquals(2, jdbc.queries.get());
		repository.store(RemehaSnapshotFixtures.json("{\"appliances\":[]}", NOW.plusSeconds(1536)));
		jdbc.queries.set(0);
		assertEquals(Status.ROW_LIMIT, repository.overview(window).status());
		assertEquals(1, jdbc.queries.get());
		assertEquals(Status.COMPLETE, repository.overview(new RemehaOverviewWindow("other-source", window.from(), window.to())).status());
	}

	@Test
	void testFailedOrCorruptReadsAreNotDisguisedAsHealthyMissingData() {
		repository.store(RemehaSnapshotFixtures.snapshot(NOW));
		jdbc.failReads = true;
		assertFailure(Reason.READ, () -> repository.latest("fixture-source"));
		jdbc.failReads = false;
		jdbc.update("UPDATE remeha_dashboard_snapshot SET payload=?,payload_bytes=2", "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		assertFailure(Reason.CORRUPT, () -> repository.latest("fixture-source"));
	}

	private PlatformTransactionManager failingCommit(boolean commitFirst) {
		var delegate = new DataSourceTransactionManager(dataSource);
		return new PlatformTransactionManager() {
			@Override
			public TransactionStatus getTransaction(TransactionDefinition definition) {
				return delegate.getTransaction(definition);
			}

			@Override
			public void commit(TransactionStatus status) {
				if (commitFirst) {
					delegate.commit(status);
				} else {
					delegate.rollback(status);
				}
				throw new TransactionSystemException("Synthetic lost commit acknowledgement");
			}

			@Override
			public void rollback(TransactionStatus status) {
				delegate.rollback(status);
			}
		};
	}

	private int count() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM remeha_dashboard_snapshot", Integer.class);
	}

	private void assertFailure(Reason reason, Runnable action) {
		var failure = assertThrows(RemehaSnapshotFailure.class, action::run);
		assertEquals(reason, failure.reason());
		assertNull(failure.getCause());
	}

	private Map<String, List<Map<String, Object>>> legacyTables() {
		var values = new LinkedHashMap<String, List<Map<String, Object>>>();
		for (String table : jdbc.queryForList("SHOW TABLES", String.class)) {
			if (!table.equals("flyway_schema_history") && !table.equals("remeha_dashboard_snapshot")
					&& !table.equals("remeha_collection") && !table.equals("remeha_collection_settings") && !table.startsWith("remeha_energy_")) {
				values.put(table, jdbc.queryForList("SELECT * FROM " + table + " ORDER BY 1"));
			}
		}
		return values;
	}

	private static final class CountingJdbc extends JdbcTemplate {
		private final AtomicInteger queries = new AtomicInteger();
		private boolean failReads;

		private CountingJdbc(DataSource source) {
			super(source);
		}

		@Override
		public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
			queries.incrementAndGet();
			if (failReads) {
				throw new DataAccessResourceFailureException("Synthetic fixture outage");
			}
			return super.query(sql, mapper, args);
		}
	}
}
