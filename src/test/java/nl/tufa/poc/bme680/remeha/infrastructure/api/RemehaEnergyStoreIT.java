package nl.tufa.poc.bme680.remeha.infrastructure.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import com.sun.net.httpserver.HttpServer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.remeha.RemehaTestClock;
import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;
import nl.tufa.poc.bme680.remeha.application.RemehaEnergyIngestion;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField.Presence;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTokens;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthenticator;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository.Outcome;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;
import nl.tufa.poc.bme680.remeha.infrastructure.auth.FileRemehaSecretVault;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaAuthStore;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaSnapshotRepository;

/** Disposable DB/fake clock; only the positive three-GET pipeline uses loopback HTTP. */
@Timeout(120)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(DatabaseFixtureExtension.class)
class RemehaEnergyStoreIT {
	private static final String DASHBOARD = "{\"appliances\":[{\"applianceId\":\"fixture-a\",\"capabilityEnergyConsumption\":true}]}";
	@TempDir
	static Path directory;
	private DataSource dataSource;
	private JdbcTemplate jdbc;
	private DataSourceTransactionManager transactions;
	private JdbcRemehaSnapshotRepository snapshots;
	private JdbcRemehaCollectionStore store;
	private JdbcRemehaEnergyRepository energy;
	private RemehaTestClock clock;
	private RemehaAuthenticator authenticator;
	private RemehaAuthentication authentication;
	private RemehaDashboardClient dashboardClient;
	private RemehaEnergyClient energyClient;
	private final RemehaResponseReader reader = new RemehaResponseReader();

	@BeforeAll
	void migrate(DatabaseFixture database) throws Exception {
		assertTrue(database.isDisposable());
		dataSource = database.dataSource();
		jdbc = new JdbcTemplate(dataSource);
		Flyway.configure().dataSource(dataSource).target("16").load().migrate();
		var beforeAuth = jdbc.queryForList("SELECT * FROM remeha_authentication");
		var beforeConsent = jdbc.queryForList("SELECT * FROM remeha_collection");
		assertEquals(2, database.flyway().migrate().migrationsExecuted);
		assertEquals(beforeAuth, jdbc.queryForList("SELECT * FROM remeha_authentication"));
		assertEquals(beforeConsent, jdbc.queryForList("SELECT * FROM remeha_collection"));
		assertEquals("18", database.flyway().info().current().getVersion().getVersion());
		assertEquals(0, database.flyway().migrate().migrationsExecuted);
		Path legacy = Files.createDirectory(directory.resolve("legacy"));
		try (var files = Files.list(Path.of("src/main/resources/db/migration"))) {
			for (var file : files.filter(p -> !p.getFileName().toString().matches("V(17|18)__.*")).toList()) {
				Files.copy(file, legacy.resolve(file.getFileName()));
			}
		}
		var previous = Flyway.configure().dataSource(dataSource).locations("filesystem:" + legacy).load();
		previous.validate();
		assertEquals(0, previous.migrate().migrationsExecuted);
		Files.writeString(directory.resolve("keys"), "active=fixture\nfixture=" + Base64.getEncoder().encodeToString(new byte[32]));
	}

	@BeforeEach
	void reset() {
		jdbc.update("""
				UPDATE remeha_collection_settings SET revision=0,dashboard_minutes=10,daily_minutes=60,
				monthly_minutes=1440,yearly_minutes=1440,processing_delay_minutes=60,
				daily_history_days=15,monthly_history_months=18 WHERE id=1
				""");
		jdbc.update("""
				UPDATE remeha_authentication SET revision=0,sealed_secret=NULL,enabled=FALSE,
				authentication_blocked=FALSE,next_attempt_ms=0,validated_at_ms=NULL,lease_owner=NULL,
				lease_until_ms=0,failures=0,last_failure=NULL WHERE id=1
				""");
		jdbc.update("""
				UPDATE remeha_collection SET source_id=?,outcome='WAITING',attempted_at_ms=NULL,
				succeeded_at_ms=NULL,next_attempt_ms=0,failures=0,lease_owner=NULL,lease_until_ms=0,completed_owner=NULL WHERE id=1
				""", "remeha-" + UUID.randomUUID());
		for (String table : List.of("remeha_dashboard_snapshot", "remeha_energy_period", "remeha_energy_poll")) {
			jdbc.update("DELETE FROM " + table);
		}
		clock = new RemehaTestClock();
		transactions = new DataSourceTransactionManager(dataSource);
		snapshots = new JdbcRemehaSnapshotRepository(jdbc, transactions);
		store = new JdbcRemehaCollectionStore(jdbc, transactions, snapshots);
		energy = new JdbcRemehaEnergyRepository(jdbc, transactions);
		authenticator = mock(RemehaAuthenticator.class);
		when(authenticator.login(anyString(), anyString())).thenAnswer(call ->
				new RemehaTokens("fixture-access", "fixture-refresh", clock.instant().plusSeconds(3600)));
		when(authenticator.refresh(anyString())).thenAnswer(call ->
				new RemehaTokens("fixture-refreshed", "fixture-refresh", clock.instant().plusSeconds(3600)));
		authentication = new RemehaAuthentication(authenticator, new FileRemehaSecretVault(directory.resolve("keys")),
				new JdbcRemehaAuthStore(jdbc, transactions), clock);
		dashboardClient = mock(RemehaDashboardClient.class);
		when(dashboardClient.dashboard(anyString(), any())).thenAnswer(call -> dashboard(DASHBOARD, call.getArgument(1)));
		energyClient = mock(RemehaEnergyClient.class);
		when(energyClient.energy(anyString(), any())).thenAnswer(call -> response("1.2300"));
	}

	@Test
	void testHourlyDailyDataAndFinalizationCursorSurviveRepositoryReload() {
		enable();
		var policy = RemehaCollectionSettings.defaults();
		var yesterday = policy.bucketStart(Granularity.DAILY, clock.instant()).minusSeconds(86400);
		var request = policy.request(store.status().sourceId(), "fixture-a", Granularity.DAILY, yesterday, clock.instant()).orElseThrow();
		String periods = java.util.stream.IntStream.range(0, 24)
				.mapToObj(h -> "{\"timeStamp\":\"" + yesterday.plusSeconds(h * 3600L) + "\",\"heatingEnergyConsumed\":1}")
				.collect(java.util.stream.Collectors.joining(","));
		assertTrue(commit(request, reader.energy(("{\"data\":[" + periods + "]}").getBytes(StandardCharsets.UTF_8)), clock.instant()));
		assertEquals(24, energy.periods(request, 64).size());
		var loaded = new JdbcRemehaEnergyRepository(jdbc, transactions).schedules(request.sourceId(), List.of("fixture-a")).getFirst();
		assertEquals(yesterday.plusSeconds(86400), loaded.finalizedUntil());
		assertEquals(Outcome.SUCCESS, energy.status(request.sourceId(), "fixture-a", Granularity.DAILY).orElseThrow().outcome());
		assertEquals(clock.instant().plusSeconds(3600).toEpochMilli(),
				energy.status(request.sourceId(), "fixture-a", Granularity.DAILY).orElseThrow().nextAttemptAt().toEpochMilli());
		assertEquals(loaded.finalizedUntil(),
				policy.request(request.sourceId(), "fixture-a", Granularity.DAILY, loaded.finalizedUntil(), clock.instant()).orElseThrow().from());
		clock.advance(3600);
		var failed = new RemehaEnergyAttempt(request, clock.instant(), null, Reason.RESPONSE, null);
		var claim = store.claim(clock.instant()).orElseThrow();
		assertTrue(store.succeededWithEnergy(claim, authentication.status().revision(),
				new RemehaSnapshot(claim.sourceId(), dashboard(DASHBOARD, clock.instant())),
				failed, clock.instant(), Duration.ofSeconds(60)));
		assertEquals(loaded.finalizedUntil(), energy.schedules(request.sourceId(), List.of("fixture-a")).getFirst().finalizedUntil());
	}

	@Test
	void testRevisionsReplaceRatherThanAccumulateAndNumericalReplayDoesNotIncrement() {
		enable();
		var request = request();
		assertTrue(commit(request, response("1.2300"), clock.instant()));
		var first = energy.periods(request, 64).getFirst();
		assertEquals(1, first.revision());
		clock.advance(60);
		assertTrue(commit(request, response("2.50"), clock.instant()));
		var revised = energy.periods(request, 64).getFirst();
		assertEquals(2, revised.revision());
		assertEquals(0, new java.math.BigDecimal("2.5").compareTo(revised.sample().period().heatingEnergyConsumed().value()));
		assertEquals(Presence.NULL, revised.sample().period().hotWaterEnergyConsumed().presence());
		assertEquals(Presence.MISSING, revised.sample().period().coolingEnergyConsumed().presence());
		assertEquals(0, new java.math.BigDecimal("3.000000000000000001")
				.compareTo(revised.sample().period().heatingEnergyDelivered().value()));
		clock.advance(60);
		assertTrue(commit(request, response("2.5000"), clock.instant()));
		assertEquals(2, energy.periods(request, 64).getFirst().revision());
		assertEquals(1, count("remeha_energy_period"));
		clock.advance(60);
		assertTrue(commit(request, response("99"), first.sample().collectedAt()));
		assertEquals(2, energy.periods(request, 64).getFirst().revision());
	}

	@Test
	void testMissingNullAndZeroReplaceEarlierValuesWithoutCarryingThemForward() {
		enable();
		var request = request();
		commit(request, response("12"), clock.instant());
		clock.advance(60);
		commit(request, reader.energy("""
				{"data":[{"timeStamp":"2026-12-29T00:00:00Z","heatingEnergyConsumed":null,"coolingEnergyConsumed":0}]}
				""".getBytes(StandardCharsets.UTF_8)), clock.instant());
		var period = energy.periods(request, 64).getFirst().sample().period();
		assertEquals(Presence.NULL, period.heatingEnergyConsumed().presence());
		assertEquals(Presence.MISSING, period.heatingEnergyDelivered().presence());
		assertEquals(0, period.coolingEnergyConsumed().value().signum());
	}

	@Test
	void testDifferentOffsetsForSamePeriodInstantUpdateOneRowWithoutDoubleCounting() {
		enable();
		var request = request();
		commit(request, reader.energy(responseJson("1").replace("2026-12-29T00:00:00Z",
				"2026-12-29T00:00:00+02:00").getBytes(StandardCharsets.UTF_8)), clock.instant());
		clock.advance(60);
		commit(request, reader.energy(responseJson("2").replace("2026-12-29T00:00:00Z",
				"2026-12-28T22:00:00Z").getBytes(StandardCharsets.UTF_8)), clock.instant());
		var stored = energy.periods(request, 64);
		assertEquals(1, stored.size());
		assertEquals(2, stored.getFirst().revision());
		assertEquals("2026-12-28T22:00:00Z", stored.getFirst().sample().period().timeStamp().source());
		assertEquals(0, new java.math.BigDecimal("2").compareTo(stored.getFirst().sample().period().heatingEnergyConsumed().value()));
		assertEquals(1, count("remeha_energy_period"));
	}

	@Test
	void testEmptyResponseIsNotZeroAndDoesNotMakeOldPeriodsFresh() {
		enable();
		var request = request();
		commit(request, response("12"), clock.instant());
		var collected = energy.periods(request, 64).getFirst().sample().collectedAt();
		clock.advance(60);
		commit(request, reader.energy("{\"startDateTimeUsed\":null,\"data\":[]}".getBytes(StandardCharsets.UTF_8)), clock.instant());
		assertEquals(Outcome.EMPTY, energy.status(request.sourceId(), request.applianceId(), request.granularity()).orElseThrow().outcome());
		assertEquals(0, energy.status(request.sourceId(), request.applianceId(), request.granularity()).orElseThrow().periodCount());
		assertEquals(collected, energy.periods(request, 64).getFirst().sample().collectedAt());
		assertEquals(1, count("remeha_energy_period"));
	}

	@Test
	void testMultipleAppliancesAndGranularitiesShareOneRequestBudgetAndDurableDueTimes() {
		enable();
		doAnswer(call -> dashboard("""
				{"appliances":[{"applianceId":"fixture-a","capabilityEnergyConsumption":true},
				{"applianceId":"fixture-b","capabilityEnergyConsumption":true}]}
				""", call.getArgument(1))).when(dashboardClient).dashboard(any(), any());
		for (int i = 0; i < 6; i++) {
			open().runOnce();
			assertEquals(i + 1, count("remeha_energy_poll"));
			clock.advance(60);
		}
		open().runOnce();
		verify(energyClient, times(6)).energy(any(), any());
		verify(dashboardClient, times(7)).dashboard(any(), any());
		assertEquals(6, count("remeha_energy_period"));
		assertEquals(7, count("remeha_dashboard_snapshot"));
		assertEquals(6, energy.schedules(store.status().sourceId(), List.of("fixture-a", "fixture-b")).size());
	}

	@Test
	void testUnsupportedCapabilitiesMakeNoEnergyRequestsOrZeroRows() {
		enable();
		doAnswer(call -> dashboard("{\"appliances\":[{\"applianceId\":\"fixture-a\",\"capabilityEnergyConsumption\":false}]}",
				call.getArgument(1))).when(dashboardClient).dashboard(any(), any());
		open().runOnce();
		verify(energyClient, org.mockito.Mockito.never()).energy(any(), any());
		assertEquals(0, count("remeha_energy_period"));
		assertEquals(0, count("remeha_energy_poll"));
		assertEquals(1, count("remeha_dashboard_snapshot"));
	}

	@Test
	void testEnergyAuthRejectionStoresValidDashboardButPausesBothKindsAcrossRestart() {
		enable();
		doThrow(new RemehaCollectionFailure(Reason.AUTHENTICATION)).when(energyClient).energy(any(), any());
		open().runOnce();
		assertTrue(authentication.status().authenticationBlocked());
		assertEquals(1, count("remeha_dashboard_snapshot"));
		assertEquals(0, count("remeha_energy_period"));
		assertEquals(Outcome.AUTHENTICATION, energy.status(store.status().sourceId(), "fixture-a", Granularity.DAILY).orElseThrow().outcome());
		assertNull(energy.status(store.status().sourceId(), "fixture-a", Granularity.DAILY).orElseThrow().periodCount());
		clock.advance(10000);
		open().runOnce();
		verify(energyClient, times(1)).energy(any(), any());
		verify(dashboardClient, times(1)).dashboard(any(), any());
		verify(authenticator, times(1)).login(any(), any());
	}

	@Test
	void testEnergyRateLimitControlsSharedDashboardAdmissionWithoutDroppingItsGoodResponse() {
		enable();
		var until = clock.instant().plusSeconds(3600);
		doThrow(new RemehaCollectionFailure(Reason.RATE_LIMIT, until)).when(energyClient).energy(any(), any());
		open().runOnce();
		assertEquals(1, count("remeha_dashboard_snapshot"));
		assertEquals(until.toEpochMilli(), store.status().nextAttemptAt().toEpochMilli());
		assertEquals(until.toEpochMilli(),
				energy.status(store.status().sourceId(), "fixture-a", Granularity.DAILY).orElseThrow().nextAttemptAt().toEpochMilli());
		clock.advance(3599);
		open().runOnce();
		verify(dashboardClient, times(1)).dashboard(any(), any());
		verify(energyClient, times(1)).energy(any(), any());
	}

	@Test
	void testDisableDuringEnergyResponseFencesAllLateWrites() {
		enable();
		doAnswer(call -> {
			authentication.setEnabled(authentication.status().revision(), false);
			return response("42");
		}).when(energyClient).energy(any(), any());
		open().runOnce();
		assertEquals(0, count("remeha_dashboard_snapshot"));
		assertEquals(0, count("remeha_energy_period"));
		assertEquals(0, count("remeha_energy_poll"));
		assertFalse(authentication.status().enabled());
	}

	@Test
	void testEnergyInFlightRetainsSharedLeaseAndPreventsAnotherDashboardOrEnergyRequest() throws Exception {
		enable();
		var entered = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		doAnswer(call -> {
			entered.countDown();
			assertTrue(release.await(10, TimeUnit.SECONDS));
			return response("1");
		}).when(energyClient).energy(any(), any());
		try (var executor = Executors.newSingleThreadExecutor()) {
			var pending = executor.submit(open()::runOnce);
			try {
				assertTrue(entered.await(10, TimeUnit.SECONDS));
				open().runOnce();
				verify(dashboardClient, times(1)).dashboard(any(), any());
				verify(energyClient, times(1)).energy(any(), any());
			} finally {
				release.countDown();
			}
			pending.get(10, TimeUnit.SECONDS);
		}
		assertEquals(1, count("remeha_dashboard_snapshot"));
		assertEquals(1, count("remeha_energy_period"));
	}

	@Test
	void testSnapshotConflictRollsBackPeriodAndPollWritesInSameTransaction() {
		enable();
		var claim = store.claim(clock.instant()).orElseThrow();
		var first = new RemehaSnapshot(claim.sourceId(), dashboard(DASHBOARD, clock.instant()));
		snapshots.store(first);
		var different = new RemehaSnapshot(claim.sourceId(),
				dashboard(DASHBOARD.replace("\"fixture-a\"", "\"fixture-a\",\"houseName\":\"different\""), clock.instant()));
		var attempt = new RemehaEnergyAttempt(request(), clock.instant(), response("42"), null, null);
		assertThrows(RemehaSnapshotFailure.class, () -> store.succeededWithEnergy(claim, authentication.status().revision(),
				different, attempt, clock.instant(), Duration.ofSeconds(60)));
		assertEquals(0, count("remeha_energy_period"));
		assertEquals(0, count("remeha_energy_poll"));
		assertNull(store.status().succeededAt());
	}

	@Test
	void testLostCommitAcknowledgementDoesNotRepeatEnergyRequestOrIncrementBackoffTwice() {
		enable();
		var once = new AtomicBoolean(true);
		snapshots = new JdbcRemehaSnapshotRepository(jdbc, new PlatformTransactionManager() {
			@Override
			public TransactionStatus getTransaction(TransactionDefinition definition) {
				return transactions.getTransaction(definition);
			}

			@Override
			public void commit(TransactionStatus status) {
				transactions.commit(status);
				if (once.getAndSet(false)) {
					throw new TransactionSystemException("Synthetic lost acknowledgement");
				}
			}

			@Override
			public void rollback(TransactionStatus status) {
				transactions.rollback(status);
			}
		});
		store = new JdbcRemehaCollectionStore(jdbc, transactions, snapshots);
		doThrow(new RemehaCollectionFailure(Reason.REMOTE)).when(energyClient).energy(any(), any());
		open().runOnce();
		assertEquals(1, count("remeha_dashboard_snapshot"));
		assertEquals(1, count("remeha_energy_poll"));
		assertEquals(1, store.status().failures());
		verify(energyClient, times(1)).energy(any(), any());
	}

	@Test
	void testCorruptOrUnreachableEnergyStorageIsNotHealthyEmptyHistory() {
		enable();
		var request = request();
		commit(request, response("12"), clock.instant());
		jdbc.update("UPDATE remeha_energy_period SET payload=?,payload_bytes=2", "{}".getBytes(StandardCharsets.UTF_8));
		var failure = assertThrows(RemehaCollectionFailure.class, () -> energy.periods(request, 64));
		assertEquals(Reason.STORAGE, failure.reason());
		assertNull(failure.getCause());
		assertThrows(IllegalArgumentException.class, () -> energy.periods(request, 65));
	}

	@Test
	void testPermittedDailyMonthlyYearlyGetsUseActualClientUtcQueriesAndAtomicStorage() throws Exception {
		enable();
		var paths = new CopyOnWriteArrayList<String>();
		var valid = new AtomicBoolean(true);
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/Mobile/api/appliances/", exchange -> {
			paths.add(exchange.getRequestURI().getPath());
			String query = URLDecoder.decode(exchange.getRequestURI().getRawQuery(), StandardCharsets.UTF_8);
			valid.set(valid.get() && "GET".equals(exchange.getRequestMethod())
					&& "Bearer fixture-access".equals(exchange.getRequestHeaders().getFirst("Authorization"))
					&& exchange.getRequestHeaders().getFirst("Ocp-Apim-Subscription-Key") != null
					&& query.contains("startDate=") && query.contains("T00:00:00Z") && query.contains("&endDate="));
			byte[] body = responseJson("1.000000000000000001").getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			try (var output = exchange.getResponseBody()) {
				output.write(body);
			}
		});
		server.start();
		try {
			energyClient = new RemehaHttpEnergyClient(
					URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/Mobile/api/"), Duration.ofSeconds(5));
			for (int i = 0; i < 3; i++) {
				open().runOnce();
				clock.advance(60);
			}
			assertTrue(valid.get());
			assertEquals(List.of("/Mobile/api/appliances/fixture-a/energyconsumption/daily",
					"/Mobile/api/appliances/fixture-a/energyconsumption/monthly",
					"/Mobile/api/appliances/fixture-a/energyconsumption/yearly"), paths);
			assertEquals(3, count("remeha_energy_period"));
			assertEquals(3, count("remeha_dashboard_snapshot"));
		} finally {
			server.stop(0);
		}
	}

	@Test
	void testCollectorPersistsWholeTerminalMonthsAndYearsInsteadOfResponseFailure() {
		enable();
		for (var granularity : Granularity.values()) {
			var request = RemehaEnergyRequest.recent(store.status().sourceId(), "fixture-a", granularity, clock.instant());
			var stamps = switch (request.granularity()) {
				case DAILY -> List.of("2026-12-29T23:59:59Z");
				case MONTHLY -> List.of("2026-10-31T23:59:59Z", "2026-11-30T23:59:59Z",
						"2026-12-31T23:59:59Z", "2027-01-31T23:59:59Z");
				case YEARLY -> List.of("2025-12-31T23:59:59Z", "2026-12-31T23:59:59Z", "2027-12-31T23:59:59Z");
			};
			String periods = stamps.stream().map(stamp -> "{\"timeStamp\":\"" + stamp + "\",\"heatingEnergyConsumed\":1.25}")
					.collect(java.util.stream.Collectors.joining(","));
			assertTrue(commit(request, reader.energy(("{\"data\":[" + periods + "]}").getBytes(StandardCharsets.UTF_8)), clock.instant()));
			clock.advance(60);
		}
		assertEquals(8, count("remeha_energy_period"));
		assertEquals(3, count("remeha_dashboard_snapshot"));
		for (var granularity : List.of(Granularity.MONTHLY, Granularity.YEARLY)) {
			var status = energy.status(store.status().sourceId(), "fixture-a", granularity).orElseThrow();
			assertEquals(Outcome.SUCCESS, status.outcome());
			assertEquals(granularity == Granularity.MONTHLY ? 4 : 3, status.periodCount());
			var last = jdbc.queryForObject("SELECT MAX(period_second) FROM remeha_energy_period WHERE granularity=?",
					Long.class, granularity.name());
			assertEquals(Instant.parse(granularity == Granularity.MONTHLY
					? "2027-01-31T23:59:59Z" : "2027-12-31T23:59:59Z").getEpochSecond(), last);
		}
	}

	private void enable() {
		var saved = authentication.validateAndSave(0, "fixture@example.invalid", "fixture-password");
		authentication.setEnabled(saved.revision(), true);
		clock.advance(60);
	}

	private boolean commit(RemehaEnergyRequest request, RemehaEnergyResponse response, Instant collectedAt) {
		var claim = store.claim(clock.instant()).orElseThrow();
		return store.succeededWithEnergy(claim, authentication.status().revision(),
				new RemehaSnapshot(claim.sourceId(), dashboard(DASHBOARD, clock.instant())),
				new RemehaEnergyAttempt(request, collectedAt, response, null, null), clock.instant(), Duration.ofSeconds(60));
	}

	private RemehaEnergyRequest request() {
		return RemehaEnergyRequest.recent(store.status().sourceId(), "fixture-a", Granularity.DAILY, clock.instant());
	}

	private RemehaCollector open() {
		return new RemehaCollector(authentication, dashboardClient, store, clock, Duration.ofSeconds(60), true,
				new RemehaEnergyIngestion(energy, energyClient, nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionEvents.NONE,
						() -> new nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings(0, 1, 60, 1440, 1440, 60, 1, 1)));
	}

	private RemehaDashboard dashboard(String json, Instant time) {
		return reader.dashboard(json.getBytes(StandardCharsets.UTF_8), time);
	}

	private RemehaEnergyResponse response(String consumed) {
		return reader.energy(responseJson(consumed).getBytes(StandardCharsets.UTF_8));
	}

	private String responseJson(String consumed) {
		return "{\"startDateTimeUsed\":\"2026-12-27T00:00:00Z\",\"endDateTimeUsed\":null,\"data\":["
				+ "{\"timeStamp\":\"2026-12-29T00:00:00Z\",\"heatingEnergyConsumed\":" + consumed
				+ ",\"hotWaterEnergyConsumed\":null,\"heatingEnergyDelivered\":3.000000000000000001,"
				+ "\"hotWaterEnergyDelivered\":4,\"coolingEnergyDelivered\":5}]}";
	}

	private int count(String table) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
	}
}
