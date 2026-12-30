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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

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
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTokens;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthenticator;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore.Outcome;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;
import nl.tufa.poc.bme680.remeha.infrastructure.auth.FileRemehaSecretVault;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaAuthStore;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaSnapshotRepository;

/** Disposable DB + fake clock. Only the successful GET pipeline uses a loopback server; no live provider requests. */
@Timeout(120)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(DatabaseFixtureExtension.class)
class RemehaCollectionIT {
	@TempDir
	static Path directory;
	private DataSource dataSource;
	private JdbcTemplate jdbc;
	private DataSourceTransactionManager transactions;
	private JdbcRemehaSnapshotRepository snapshots;
	private JdbcRemehaCollectionStore store;
	private RemehaTestClock clock;
	private FileRemehaSecretVault vault;
	private RemehaAuthenticator authenticator;
	private RemehaAuthentication authentication;
	private RemehaDashboardClient client;
	private RemehaCollector collector;

	@BeforeAll
	void migrate(DatabaseFixture database) throws Exception {
		assertTrue(database.isDisposable(), "Collection checks require an isolated disposable database");
		dataSource = database.dataSource();
		jdbc = new JdbcTemplate(dataSource);
		var beforeVersion = Flyway.configure().dataSource(dataSource).target("15").load();
		beforeVersion.migrate();
		jdbc.update("UPDATE remeha_authentication SET sealed_secret='synthetic-prior-ciphertext',enabled=TRUE,validated_at_ms=123 WHERE id=1");
		var beforeAuth = jdbc.queryForList("SELECT * FROM remeha_authentication");
		var beforePasskeys = jdbc.queryForList("SELECT * FROM passkey_feature_control");
		assertEquals(3, database.flyway().migrate().migrationsExecuted);
		assertEquals(beforeAuth, jdbc.queryForList("SELECT * FROM remeha_authentication"));
		assertEquals(beforePasskeys, jdbc.queryForList("SELECT * FROM passkey_feature_control"));
		assertTrue(jdbc.queryForObject("SELECT source_id FROM remeha_collection WHERE id=1", String.class).startsWith("remeha-"));
		assertEquals(0, database.flyway().migrate().migrationsExecuted);
		Path legacy = Files.createDirectory(directory.resolve("legacy"));
		try (var files = Files.list(Path.of("src/main/resources/db/migration"))) {
			for (var file : files.filter(p -> !p.getFileName().toString().matches("V(16|17|18)__.*")).toList()) {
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
				UPDATE remeha_authentication SET revision=0,sealed_secret=NULL,enabled=FALSE,
				authentication_blocked=FALSE,next_attempt_ms=0,validated_at_ms=NULL,lease_owner=NULL,
				lease_until_ms=0,failures=0,last_failure=NULL WHERE id=1
				""");
		jdbc.update("""
				UPDATE remeha_collection SET source_id=?,outcome='WAITING',attempted_at_ms=NULL,
				succeeded_at_ms=NULL,next_attempt_ms=0,failures=0,lease_owner=NULL,lease_until_ms=0,completed_owner=NULL WHERE id=1
				""", "remeha-" + UUID.randomUUID());
		jdbc.update("DELETE FROM remeha_dashboard_snapshot");
		clock = new RemehaTestClock();
		transactions = new DataSourceTransactionManager(dataSource);
		snapshots = new JdbcRemehaSnapshotRepository(jdbc, transactions);
		store = new JdbcRemehaCollectionStore(jdbc, transactions, snapshots);
		vault = new FileRemehaSecretVault(directory.resolve("keys"));
		authenticator = mock(RemehaAuthenticator.class);
		when(authenticator.login(anyString(), anyString())).thenAnswer(call -> tokens("access"));
		when(authenticator.refresh(anyString())).thenAnswer(call -> tokens("refreshed"));
		authentication = new RemehaAuthentication(authenticator, vault, new JdbcRemehaAuthStore(jdbc, transactions), clock);
		client = mock(RemehaDashboardClient.class);
		when(client.dashboard(anyString(), any())).thenAnswer(call -> new RemehaDashboard(call.getArgument(1), List.of()));
		collector = open();
	}

	@Test
	void testValidationConsentIntervalAndTokenReuseAreIndependentGates() {
		collector.runOnce();
		verify(authenticator, never()).login(anyString(), anyString());
		var saved = authentication.validateAndSave(0, "fixture@example.invalid", "fixture-password");
		clock.advance(60);
		collector.runOnce();
		verify(client, never()).dashboard(any(), any());
		authentication.setEnabled(saved.revision(), true);
		collector.runOnce();
		assertEquals(1, count());
		assertEquals(Outcome.SUCCESS, store.status().outcome());
		var source = store.status().sourceId();
		clock.advance(59);
		open().runOnce();
		assertEquals(1, count());
		clock.advance(1);
		open().runOnce();
		assertEquals(2, count());
		assertEquals(source, store.status().sourceId());
		verify(authenticator, times(1)).login(anyString(), anyString());
		verify(authenticator, never()).refresh(anyString());
	}

	@Test
	void testPermittedAuthenticatedDashboardGetReachesAtomicTypedStorage() throws Exception {
		byte[] body = Files.readAllBytes(Path.of("src/test/resources/remeha/dashboard.json"));
		var requests = new AtomicInteger();
		var validHeaders = new AtomicBoolean(true);
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/Mobile/api/homes/dashboard", exchange -> {
			requests.incrementAndGet();
			validHeaders.set(validHeaders.get() && "GET".equals(exchange.getRequestMethod())
					&& "Bearer fixture-access".equals(exchange.getRequestHeaders().getFirst("Authorization"))
					&& exchange.getRequestHeaders().getFirst("Ocp-Apim-Subscription-Key") != null
					&& exchange.getRequestURI().getQuery().startsWith("t="));
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			try (var output = exchange.getResponseBody()) {
				output.write(body);
			}
		});
		server.start();
		try {
			client = new RemehaHttpDashboardClient(
					URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/Mobile/api/homes/dashboard"), Duration.ofSeconds(5));
			collector = open();
			enable();
			collector.runOnce();
			assertEquals(1, requests.get());
			assertTrue(validHeaders.get());
			var source = store.status().sourceId();
			var actual = snapshots.latest(source).orElseThrow().dashboard();
			var expected = new RemehaResponseReader().dashboard(body, clock.instant());
			assertEquals(expected.appliances().size(), actual.appliances().size());
			assertEquals(2, actual.appliances().getFirst().climateZones().value().size());
			assertEquals(2, actual.appliances().getFirst().hotWaterZones().value().size());
			assertEquals(0, expected.appliances().getFirst().waterPressure().value()
					.compareTo(actual.appliances().getFirst().waterPressure().value()));
			assertEquals(clock.instant(), actual.collectedAt());
			assertEquals(Outcome.SUCCESS, store.status().outcome());
			assertEquals(1, count());
		} finally {
			server.stop(0);
		}
	}

	@Test
	void testApiAuthRejectionDurablyPausesAndRevalidationRequiresNewConsentAndSource() {
		enable();
		collector.runOnce();
		String oldSource = store.status().sourceId();
		var lastSuccess = store.status().succeededAt();
		clock.advance(60);
		doThrow(new RemehaCollectionFailure(Reason.AUTHENTICATION)).when(client).dashboard(any(), any());
		collector.runOnce();
		assertTrue(authentication.status().authenticationBlocked());
		assertEquals(Outcome.AUTHENTICATION, store.status().outcome());
		clock.advance(10000);
		for (int i = 0; i < 10; i++) {
			open().runOnce();
		}
		assertEquals(lastSuccess, store.status().succeededAt());
		assertEquals(1, count());
		verify(client, times(2)).dashboard(any(), any());
		verify(authenticator, never()).refresh(anyString());
		assertThrows(RemehaAuthFailure.class, () -> authentication.setEnabled(authentication.status().revision(), true));
		var saved = authentication.validateAndSave(authentication.status().revision(), "other@example.invalid", "new-password");
		assertFalse(saved.enabled());
		assertFalse(saved.authenticationBlocked());
		assertFalse(oldSource.equals(store.status().sourceId()));
		assertNull(store.status().succeededAt());
		assertTrue(snapshots.latest(oldSource).isPresent());
		open().runOnce();
		verify(client, times(2)).dashboard(any(), any());
	}

	@Test
	void testRefreshRejectionCannotRetryAfterRestartAndNeverFallsBackToPasswordLogin() {
		enable();
		clock.advance(3600);
		when(authenticator.refresh(anyString())).thenThrow(new RemehaAuthFailure(RemehaAuthFailure.Reason.AUTHENTICATION));
		collector.runOnce();
		assertTrue(authentication.status().authenticationBlocked());
		clock.advance(100000);
		open().runOnce();
		open().runOnce();
		verify(authenticator, times(1)).refresh(anyString());
		verify(authenticator, times(1)).login(anyString(), anyString());
		verify(client, never()).dashboard(any(), any());
		assertEquals(0, count());
	}

	@Test
	void testRateLimitRetryAfterSurvivesRestartAndDisableEnableWithoutErasingLastSuccess() {
		enable();
		collector.runOnce();
		var success = store.status().succeededAt();
		clock.advance(60);
		var until = clock.instant().plusSeconds(3600);
		doThrow(new RemehaCollectionFailure(Reason.RATE_LIMIT, until)).when(client).dashboard(any(), any());
		collector.runOnce();
		assertEquals(until.toEpochMilli(), store.status().nextAttemptAt().toEpochMilli());
		assertEquals(success, store.status().succeededAt());
		assertEquals(Outcome.RATE_LIMIT, store.status().outcome());
		authentication.setEnabled(authentication.status().revision(), false);
		authentication.setEnabled(authentication.status().revision(), true);
		clock.advance(3599);
		open().runOnce();
		verify(client, times(2)).dashboard(any(), any());
		clock.advance(1);
		doAnswer(call -> new RemehaDashboard(call.getArgument(1), List.of())).when(client).dashboard(any(), any());
		open().runOnce();
		assertEquals(2, count());
		assertEquals(Outcome.SUCCESS, store.status().outcome());
	}

	@Test
	void testRefreshRemoteRetryAfterIsDurableAndKeepsSourceAcrossTokenRotation() {
		enable();
		String source = store.status().sourceId();
		clock.advance(3600);
		var until = clock.instant().plusSeconds(1800);
		when(authenticator.refresh(anyString())).thenThrow(new RemehaAuthFailure(RemehaAuthFailure.Reason.REMOTE, until));
		collector.runOnce();
		assertFalse(authentication.status().authenticationBlocked());
		assertEquals(until.toEpochMilli(), authentication.status().nextAttemptAt().toEpochMilli());
		clock.advance(1799);
		open().runOnce();
		verify(authenticator, times(1)).refresh(anyString());
		clock.advance(1);
		doAnswer(call -> tokens("refreshed")).when(authenticator).refresh(anyString());
		open().runOnce();
		verify(authenticator, times(2)).refresh(anyString());
		verify(authenticator, times(1)).login(anyString(), anyString());
		assertEquals(1, count());
		assertEquals(source, store.status().sourceId());
	}

	@Test
	void testTransientFailureBackoffIsDurableBoundedAndNeverCreatesFreshRows() {
		enable();
		for (int i = 0; i < 8; i++) {
			Reason reason = List.of(Reason.TRANSPORT, Reason.REMOTE, Reason.RESPONSE).get(i % 3);
			doThrow(new RemehaCollectionFailure(reason)).when(client).dashboard(any(), any());
			open().runOnce();
			assertEquals(0, count());
			assertNull(store.status().succeededAt());
			int delay = (int) Math.min(3600, 60L << Math.min(i, 6));
			assertEquals(clock.instant().plusSeconds(delay).toEpochMilli(), store.status().nextAttemptAt().toEpochMilli());
			clock.advance(delay - 1);
			open().runOnce();
			verify(client, times(i + 1)).dashboard(any(), any());
			clock.advance(1);
		}
	}

	@Test
	void testDisableAndReenableFenceLateSuccessfulDashboardWithoutResettingCooldown() {
		enable();
		doAnswer(call -> {
			authentication.setEnabled(authentication.status().revision(), false);
			authentication.setEnabled(authentication.status().revision(), true);
			return new RemehaDashboard(call.getArgument(1), List.of());
		}).when(client).dashboard(any(), any());
		collector.runOnce();
		assertEquals(0, count());
		assertNull(store.status().succeededAt());
		assertEquals(Outcome.WAITING, store.status().outcome());
		open().runOnce();
		verify(client, times(1)).dashboard(any(), any());
	}

	@Test
	void testAccountReplacementFencesLateAuthRejectionAndOldPayload() {
		enable();
		String oldSource = store.status().sourceId();
		doAnswer(call -> {
			authentication.validateAndSave(authentication.status().revision(), "replacement@example.invalid", "new-password");
			throw new RemehaCollectionFailure(Reason.AUTHENTICATION);
		}).when(client).dashboard(any(), any());
		collector.runOnce();
		assertFalse(authentication.status().authenticationBlocked());
		assertFalse(authentication.status().enabled());
		assertFalse(oldSource.equals(store.status().sourceId()));
		assertEquals(Outcome.DISABLED, store.status().outcome());
		assertEquals(0, count());
	}

	@Test
	void testDatabaseLeasePreventsOverlapAcrossCollectorInstances() throws Exception {
		enable();
		var entered = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		doAnswer(call -> {
			entered.countDown();
			assertTrue(release.await(10, TimeUnit.SECONDS));
			return new RemehaDashboard(call.getArgument(1), List.of());
		}).when(client).dashboard(any(), any());
		try (var executor = Executors.newSingleThreadExecutor()) {
			var pending = executor.submit(collector::runOnce);
			try {
				assertTrue(entered.await(10, TimeUnit.SECONDS));
				open().runOnce();
				verify(client, times(1)).dashboard(any(), any());
			} finally {
				release.countDown();
			}
			pending.get(10, TimeUnit.SECONDS);
		}
		assertEquals(1, count());
	}

	@Test
	void testUnfinishedExpiredLeasePausesRatherThanRepeatingAnUncertainRequest() {
		enable();
		var old = store.claim(clock.instant()).orElseThrow();
		clock.advance(120);
		assertTrue(store.claim(clock.instant()).isEmpty());
		assertFalse(store.succeeded(old, authentication.status().revision(),
				new RemehaSnapshot(old.sourceId(), new RemehaDashboard(clock.instant(), List.of())), clock.instant(), Duration.ofSeconds(60)));
		assertTrue(authentication.status().authenticationBlocked());
		open().runOnce();
		verify(client, never()).dashboard(any(), any());
		assertEquals(0, count());
	}

	@Test
	void testUnpersistedAuthRejectionCannotCauseMoreRequestsAfterRecoveryOrRestart() {
		enable();
		doThrow(new RemehaCollectionFailure(Reason.AUTHENTICATION)).when(client).dashboard(any(), any());
		store = new JdbcRemehaCollectionStore(jdbc, transactions, snapshots) {
			@Override
			public void failed(Claim claim, Long revision, Reason reason, java.time.Instant retryAt, java.time.Instant now) {
				throw new RemehaCollectionFailure(Reason.STORAGE);
			}
		};
		open().runOnce();
		store = new JdbcRemehaCollectionStore(jdbc, transactions, snapshots);
		clock.advance(120);
		open().runOnce();
		assertTrue(authentication.status().authenticationBlocked());
		clock.advance(10000);
		open().runOnce();
		verify(client, times(1)).dashboard(any(), any());
		verify(authenticator, times(1)).login(anyString(), anyString());
		assertEquals(0, count());
	}

	@Test
	void testLostCommitAcknowledgementRetriesExactSnapshotAndStatusAtomically() {
		enable();
		var failOnce = new AtomicBoolean(true);
		var uncertain = new JdbcRemehaSnapshotRepository(jdbc, new PlatformTransactionManager() {
			@Override
			public TransactionStatus getTransaction(TransactionDefinition definition) {
				return transactions.getTransaction(definition);
			}

			@Override
			public void commit(TransactionStatus status) {
				transactions.commit(status);
				if (failOnce.getAndSet(false)) {
					throw new TransactionSystemException("Synthetic lost acknowledgement");
				}
			}

			@Override
			public void rollback(TransactionStatus status) {
				transactions.rollback(status);
			}
		});
		store = new JdbcRemehaCollectionStore(jdbc, transactions, uncertain);
		open().runOnce();
		assertEquals(1, count());
		assertEquals(Outcome.SUCCESS, store.status().outcome());
		assertEquals(clock.instant().toEpochMilli(), store.status().succeededAt().toEpochMilli());
		verify(client, times(1)).dashboard(any(), any());
	}

	@Test
	void testSnapshotConflictRollsBackSuccessStatusAndLeavesExistingRowUntouched() {
		enable();
		var claim = store.claim(clock.instant()).orElseThrow();
		var first = new RemehaSnapshot(claim.sourceId(), new RemehaDashboard(clock.instant(), List.of()));
		snapshots.store(first);
		byte[] before = jdbc.queryForObject("SELECT payload FROM remeha_dashboard_snapshot", byte[].class);
		var different = new RemehaSnapshot(claim.sourceId(), new RemehaResponseReader().dashboard(
				"{\"appliances\":[{\"applianceId\":\"fixture-appliance\"}]}".getBytes(StandardCharsets.UTF_8), clock.instant()));
		assertThrows(RemehaSnapshotFailure.class, () -> store.succeeded(claim, authentication.status().revision(),
				different, clock.instant(), Duration.ofSeconds(60)));
		assertEquals(Outcome.RUNNING, store.status().outcome());
		assertNull(store.status().succeededAt());
		org.junit.jupiter.api.Assertions.assertArrayEquals(before,
				jdbc.queryForObject("SELECT payload FROM remeha_dashboard_snapshot", byte[].class));
		assertTrue(store.succeeded(claim, authentication.status().revision(), first, clock.instant(), Duration.ofSeconds(60)));
		assertTrue(store.succeeded(claim, authentication.status().revision(), first, clock.instant(), Duration.ofSeconds(60)));
		assertEquals(1, count());
	}

	private void enable() {
		var saved = authentication.validateAndSave(authentication.status().revision(), "fixture@example.invalid", "fixture-password");
		authentication.setEnabled(saved.revision(), true);
		clock.advance(60);
	}

	private RemehaTokens tokens(String prefix) {
		return new RemehaTokens("fixture-" + prefix, "fixture-refresh", clock.instant().plusSeconds(3600));
	}

	private RemehaCollector open() {
		return new RemehaCollector(authentication, client, store, clock, Duration.ofSeconds(60), true);
	}

	private int count() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM remeha_dashboard_snapshot", Integer.class);
	}
}
