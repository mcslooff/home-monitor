package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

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

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTokens;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthenticator;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthStore;
import nl.tufa.poc.bme680.remeha.infrastructure.auth.FileRemehaSecretVault;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaAuthStore;

@Timeout(120)
@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RemehaAuthenticationIT {
	@TempDir
	Path directory;
	private DataSource dataSource;
	private JdbcTemplate jdbc;
	private RemehaAuthStore store;
	private RemehaAuthentication service;
	private RemehaAuthenticator authenticator;
	private FileRemehaSecretVault vault;
	private final MutableClock clock = new MutableClock();

	@BeforeAll
	void migrate(DatabaseFixture database) {
		Flyway.configure().dataSource(database.dataSource()).target("13").load().migrate();
		dataSource = database.dataSource();
		jdbc = new JdbcTemplate(dataSource);
		var before = jdbc.queryForList("SELECT * FROM passkey_feature_control");
		assertEquals(5, database.flyway().migrate().migrationsExecuted);
		assertEquals(before, jdbc.queryForList("SELECT * FROM passkey_feature_control"));
		assertEquals("18", database.flyway().info().current().getVersion().getVersion());
		assertEquals(0, database.flyway().migrate().migrationsExecuted);
	}

	@BeforeEach
	void reset() throws Exception {
		jdbc.update("""
				UPDATE remeha_authentication SET revision=0,sealed_secret=NULL,enabled=FALSE,
				authentication_blocked=FALSE,next_attempt_ms=0,validated_at_ms=NULL,lease_owner=NULL,
				lease_until_ms=0,failures=0,last_failure=NULL WHERE id=1
				""");
		clock.now = Instant.parse("2026-12-28T12:00:00Z");
		Files.writeString(directory.resolve("keys"), keyFile(1));
		vault = new FileRemehaSecretVault(directory.resolve("keys"));
		store = openStore();
		authenticator = mock(RemehaAuthenticator.class);
		when(authenticator.login(anyString(), anyString())).thenAnswer(call -> tokens("access"));
		when(authenticator.refresh(anyString())).thenAnswer(call -> tokens("refreshed-access"));
		service = openService();
	}

	@Test
	void testFailedValidationStoresNothingAndDoesNotRetryAfterRestart() {
		when(authenticator.login(anyString(), anyString())).thenThrow(new RemehaAuthFailure(Reason.AUTHENTICATION));
		assertReason(Reason.AUTHENTICATION, () -> service.validateAndSave(0, "fixture@example.invalid", "fixture-password"));
		assertNull(store.read().sealedSecret());
		assertNull(store.read().validatedAt());
		assertFalse(service.status().configured());
		assertFalse(service.status().enabled());
		service = openService();
		clock.advance(10000);
		assertReason(Reason.DISABLED, service::access);
		verify(authenticator, times(1)).login(anyString(), anyString());
	}

	@Test
	void testValidCredentialsAreEncryptedAndRequireSeparateEnable() {
		var saved = save();
		assertTrue(saved.configured());
		assertFalse(saved.enabled());
		assertEquals(clock.instant(), saved.validatedAt());
		String ciphertext = store.read().sealedSecret();
		assertFalse(ciphertext.contains("fixture-password"));
		assertFalse(ciphertext.contains("fixture@example.invalid"));
		assertFalse(ciphertext.contains("fixture-access"));
		var decoded = vault.open(ciphertext);
		assertEquals("fixture-password", decoded.password());
		assertReason(Reason.DISABLED, service::access);
		var enabled = service.setEnabled(saved.revision(), true);
		clock.advance(60);
		assertEquals("fixture-access", service.access().token());
		assertEquals(enabled.revision(), service.access().revision());
		verify(authenticator, times(1)).login(anyString(), anyString());
		verify(authenticator, never()).refresh(anyString());
		assertFalse(store.read().toString().contains(ciphertext));
		assertFalse(service.access().toString().contains("fixture-access"));
	}

	@Test
	void testRefreshIsSerializedAndRejectionRemainsPausedAcrossRestart() {
		enable();
		clock.advance(3600);
		var refreshed = service.access();
		assertEquals("fixture-refreshed-access", refreshed.token());
		assertEquals(store.read().revision(), refreshed.revision());
		clock.advance(5);
		assertEquals(refreshed, service.access());
		verify(authenticator, times(1)).refresh(anyString());
		service.authenticationRejected(refreshed.revision());
		store = openStore();
		service = openService();
		clock.advance(100000);
		assertReason(Reason.AUTHENTICATION, service::access);
		assertReason(Reason.AUTHENTICATION, service::access);
		assertReason(Reason.AUTHENTICATION, () -> service.setEnabled(service.status().revision(), true));
		verify(authenticator, times(1)).refresh(anyString());
		verify(authenticator, times(1)).login(anyString(), anyString());
	}

	@Test
	void testFailedReplacementPreservesPreviouslyValidatedCredentialsAndEnablement() {
		enable();
		String original = store.read().sealedSecret();
		clock.advance(60);
		when(authenticator.login(anyString(), anyString())).thenThrow(new RemehaAuthFailure(Reason.AUTHENTICATION));
		assertReason(Reason.AUTHENTICATION, () -> service.validateAndSave(service.status().revision(),
				"replacement@example.invalid", "wrong-fixture-password"));
		assertEquals(original, store.read().sealedSecret());
		assertTrue(service.status().enabled());
		assertFalse(service.status().authenticationBlocked());
		assertReason(Reason.BUSY, () -> service.validateAndSave(service.status().revision(),
				"replacement@example.invalid", "wrong-fixture-password"));
		verify(authenticator, times(2)).login(anyString(), anyString());
	}

	@Test
	void testConcurrentValidationAndDisableFenceLateSuccessfulLogin() throws Exception {
		var entered = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		when(authenticator.login(anyString(), anyString())).thenAnswer(call -> {
			entered.countDown();
			assertTrue(release.await(10, TimeUnit.SECONDS));
			return tokens("access");
		});
		try (var executor = Executors.newSingleThreadExecutor()) {
			var pending = executor.submit(() -> service.validateAndSave(0, "fixture@example.invalid", "fixture-password"));
			try {
				assertTrue(entered.await(10, TimeUnit.SECONDS));
				assertReason(Reason.BUSY, () -> service.validateAndSave(service.status().revision(),
						"other@example.invalid", "other-password"));
				service.setEnabled(service.status().revision(), false);
			} finally {
				release.countDown();
			}
			var failure = assertThrows(ExecutionException.class, () -> pending.get(10, TimeUnit.SECONDS));
			assertEquals(Reason.STALE, ((RemehaAuthFailure) failure.getCause()).reason());
		}
		assertNull(store.read().sealedSecret());
		assertFalse(service.status().enabled());
		verify(authenticator, times(1)).login(anyString(), anyString());
	}

	@Test
	void testUncertainRefreshClaimCannotBeRetriedByAnotherProcessOrRestart() {
		enable();
		clock.advance(3600);
		var claim = store.claim(service.status().revision(), false, clock.instant());
		store = openStore();
		service = openService();
		assertReason(Reason.AUTHENTICATION, service::access);
		clock.advance(1000);
		assertReason(Reason.AUTHENTICATION, service::access);
		assertTrue(service.status().authenticationBlocked());
		assertFalse(store.complete(claim, store.read().sealedSecret(), clock.instant()));
		verify(authenticator, never()).refresh(anyString());
	}

	@Test
	void testTransientRefreshFailureHasDurableBackoffButNeverUsesPasswordFallback() {
		enable();
		clock.advance(3600);
		when(authenticator.refresh(anyString())).thenThrow(new RemehaAuthFailure(Reason.TRANSPORT));
		assertReason(Reason.TRANSPORT, service::access);
		assertFalse(service.status().authenticationBlocked());
		service = openService();
		assertReason(Reason.BUSY, service::access);
		assertReason(Reason.BUSY, service::access);
		verify(authenticator, times(1)).refresh(anyString());
		clock.advance(120);
		doThrow(new RemehaAuthFailure(Reason.AUTHENTICATION)).when(authenticator).refresh(anyString());
		assertReason(Reason.AUTHENTICATION, service::access);
		clock.advance(100000);
		assertReason(Reason.AUTHENTICATION, service::access);
		verify(authenticator, times(2)).refresh(anyString());
		verify(authenticator, times(1)).login(anyString(), anyString());
	}

	@Test
	void testMissingKeyPreventsValidationAndWrongKeyDurablyBlocksReads() throws Exception {
		service = new RemehaAuthentication(authenticator, new FileRemehaSecretVault(null), store, clock);
		assertReason(Reason.KEY, () -> service.validateAndSave(0, "fixture@example.invalid", "fixture-password"));
		verify(authenticator, never()).login(anyString(), anyString());
		service = openService();
		enable();
		clock.advance(60);
		Files.writeString(directory.resolve("keys"), keyFile(2));
		assertReason(Reason.KEY, service::access);
		Files.writeString(directory.resolve("keys"), keyFile(1));
		service = openService();
		assertReason(Reason.AUTHENTICATION, service::access);
	}

	@Test
	void testStaleRejectionAndExpiredLeaseCannotOverwriteNewConfiguration() {
		enable();
		long oldRevision = service.status().revision();
		clock.advance(60);
		var replaced = service.validateAndSave(oldRevision, "new@example.invalid", "new-password");
		assertFalse(replaced.enabled());
		service.authenticationRejected(oldRevision);
		assertFalse(service.status().authenticationBlocked());
		assertEquals("new-password", vault.open(store.read().sealedSecret()).password());
		assertReason(Reason.STALE, () -> store.claim(oldRevision, true, clock.instant()));
	}

	private RemehaAuthentication.Status save() {
		return service.validateAndSave(service.status().revision(), "fixture@example.invalid", "fixture-password");
	}

	private void enable() {
		var saved = save();
		service.setEnabled(saved.revision(), true);
	}

	private RemehaTokens tokens(String prefix) {
		return new RemehaTokens("fixture-" + prefix, "fixture-refresh", clock.instant().plusSeconds(3600));
	}

	private RemehaAuthStore openStore() {
		return new JdbcRemehaAuthStore(jdbc, new DataSourceTransactionManager(dataSource));
	}

	private RemehaAuthentication openService() {
		return new RemehaAuthentication(authenticator, vault, store, clock);
	}

	private String keyFile(int value) {
		byte[] key = new byte[32];
		java.util.Arrays.fill(key, (byte) value);
		return "active=fixture\nfixture=" + Base64.getEncoder().encodeToString(key);
	}

	private void assertReason(Reason reason, Runnable action) {
		var failure = assertThrows(RemehaAuthFailure.class, action::run);
		assertEquals(reason, failure.reason());
		assertNull(failure.getCause());
	}

	private static final class MutableClock extends Clock {
		private volatile Instant now;

		void advance(long seconds) {
			now = now.plusSeconds(seconds);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
