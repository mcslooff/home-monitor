package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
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

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.CredentialRecoveryService;
import nl.tufa.poc.bme680.identity.application.PasskeyFeatureService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService.VerifiedUsage;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyFeatureRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.JdbcPasskeyFeatureRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.HttpUserEntity;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.JpaHttpUserRepositoryAdapter;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.JpaPasskeyRepositoryAdapter;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.JpaUserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;
import nl.tufa.poc.bme680.security.WebSecurity;

@ExtendWith(DatabaseFixtureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PasskeyStoreIT {
	private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
	private DatabaseFixture database;
	private ConfigurableApplicationContext context;
	private HttpUserRepository users;
	private PasskeyRepository credentials;
	private UserAdministrationTransaction transaction;
	private PasskeyStorageService service;
	private PasswordHash hash;

	@BeforeAll
	void start(DatabaseFixture fixture) {
		assertTrue(fixture.isDisposable(), "Passkey lifecycle tests require a disposable MariaDB");
		database = fixture;
		hash = new PasswordHash(new WebSecurity().passwordEncoder().encode("disposable-test-password"));
		reopen();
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
	void testPasskeyFeatureChangesPersistAcrossRestartAndIgnoreNewBootstrapDefaults() {
		var actor = users.save(new HttpUser(null, "features" + UUID.randomUUID().toString().replace("-", ""),
				hash, true, Set.of(Role.ADMIN)));
		var owner = user();
		var access = access(owner);
		var handle = service.userHandle(access);
		var key = credential(handle);
		service.register(access, key);
		var existingKeys = transaction.execute(() -> credentials.findActive(owner.id()));
		var features = features();
		features.initialize(false, false);
		var initial = features.current();
		var saved = features.change(actor.id(), actor.sessionRevision(), "disposable-test-password",
				initial.revision(), !initial.registrationEnabled(), !initial.loginEnabled());
		reopen();
		var restarted = features();
		restarted.initialize(initial.registrationEnabled(), initial.loginEnabled());
		assertEquals(saved, restarted.current());
		assertEquals(actor, users.findById(actor.id()).orElseThrow());
		assertEquals(owner, users.findById(owner.id()).orElseThrow());
		assertEquals(existingKeys, transaction.execute(() -> credentials.findActive(owner.id())));
	}

	@Test
	void testJdbcFeatureWriteRollsBackWithIdentityLifecycleTransaction() {
		var features = features();
		features.initialize(false, false);
		var before = features.current();
		var repository = context.getBean(PasskeyFeatureRepository.class);
		assertThrows(IllegalStateException.class, () -> transaction.execute(() -> {
			assertTrue(repository.update(before.revision(),
					new PasskeyFeatures(!before.registrationEnabled(), before.loginEnabled(), before.revision() + 1)));
			throw new IllegalStateException("disposable rollback");
		}));
		assertEquals(before, features.current());
	}

	private PasskeyFeatureService features() {
		var encoder = new WebSecurity().passwordEncoder();
		return new PasskeyFeatureService(context.getBean(PasskeyFeatureRepository.class), users,
				(raw, stored) -> encoder.matches(raw, stored.encoded()), transaction);
	}

	@Test
	void testOrdinaryResetPreservesKeysButExplicitRecoveryRevokesAllAndChangesPasswordAtomically() {
		var actor = users.save(new HttpUser(null, "recovery" + UUID.randomUUID().toString().replace("-", ""),
				hash, true, Set.of(Role.ADMIN)));
		var owner = user();
		var access = access(owner);
		var handle = service.userHandle(access);
		var first = credential(handle);
		var second = credential(handle);
		service.register(access, first);
		service.register(access, second);
		var encoder = new WebSecurity().passwordEncoder();
		var administration = new UserAdministrationService(users,
				raw -> new PasswordHash(encoder.encode(raw)), transaction);
		administration.resetPassword(owner.id(), "ordinary-reset-password");
		var afterReset = users.findById(owner.id()).orElseThrow();
		assertEquals(owner.sessionRevision() + 1, afterReset.sessionRevision());
		assertEquals(2, transaction.execute(() -> credentials.findActive(owner.id())).size());
		var recovery = new CredentialRecoveryService(users, credentials,
				raw -> new PasswordHash(encoder.encode(raw)),
				(raw, stored) -> encoder.matches(raw, stored.encoded()), transaction, Clock.fixed(NOW, ZoneOffset.UTC));
		recovery.recover(actor.id(), actor.sessionRevision(), "disposable-test-password",
				owner.id(), owner.username(), "full-recovery-password");
		var recovered = users.findById(owner.id()).orElseThrow();
		assertEquals(owner.sessionRevision() + 2, recovered.sessionRevision());
		assertEquals(owner.roles(), recovered.roles());
		assertEquals(owner.enabled(), recovered.enabled());
		assertTrue(encoder.matches("full-recovery-password", recovered.passwordHash().encoded()));
		assertFalse(encoder.matches("ordinary-reset-password", recovered.passwordHash().encoded()));
		transaction.execute(() -> {
			assertTrue(credentials.findActive(owner.id()).isEmpty());
			assertEquals(handle, credentials.findUserHandle(owner.id()).orElseThrow());
			for (var key : java.util.List.of(first, second)) {
				assertTrue(credentials.isCredentialIdReserved(key.credentialId()));
				assertTrue(credentials.findActiveById(key.credentialId()).isEmpty());
			}
			return null;
		});
		assertThrows(PasskeyStorageException.class, () -> service.authenticate(first.credentialId(), handle,
				record -> { throw new AssertionError("A revoked credential must not reach verification"); }));
		assertEquals(actor, users.findById(actor.id()).orElseThrow());
	}

	@Test
	void testRecoveryPasswordWriteFailureRollsBackEveryRevocation() {
		var actor = users.save(new HttpUser(null, "rollback" + UUID.randomUUID().toString().replace("-", ""),
				hash, true, Set.of(Role.ADMIN)));
		var owner = user();
		var access = access(owner);
		var handle = service.userHandle(access);
		service.register(access, credential(handle));
		service.register(access, credential(handle));
		var before = transaction.execute(() -> credentials.findActive(owner.id()));
		var failingUsers = org.mockito.Mockito.mock(HttpUserRepository.class);
		org.mockito.Mockito.when(failingUsers.findById(org.mockito.ArgumentMatchers.anyLong()))
				.thenAnswer(invocation -> users.findById(invocation.getArgument(0)));
		org.mockito.Mockito.when(failingUsers.save(org.mockito.ArgumentMatchers.any()))
				.thenThrow(new IllegalStateException("Disposable write failure"));
		var encoder = new WebSecurity().passwordEncoder();
		var recovery = new CredentialRecoveryService(failingUsers, credentials,
				raw -> new PasswordHash(encoder.encode(raw)),
				(raw, stored) -> encoder.matches(raw, stored.encoded()), transaction, Clock.fixed(NOW, ZoneOffset.UTC));
		assertThrows(IllegalStateException.class, () -> recovery.recover(actor.id(), actor.sessionRevision(),
				"disposable-test-password", owner.id(), owner.username(), "replacement-password"));
		assertEquals(owner, users.findById(owner.id()).orElseThrow());
		assertEquals(before, transaction.execute(() -> credentials.findActive(owner.id())));
	}

	@Test
	void testRegistrationVerificationFailureDoesNotCreateOrReserveCredential() {
		var user = user();
		var access = access(user);
		var key = credential(service.userHandle(access));
		assertThrows(IllegalStateException.class, () -> service.registerVerified(access, snapshot -> {
			assertEquals(user.id(), snapshot.account().id());
			assertEquals(key.userHandle(), snapshot.userHandle());
			throw new IllegalStateException("Disposable verification failure");
		}));
		assertTrue(service.list(access).isEmpty());
		assertFalse(transaction.execute(() -> credentials.isCredentialIdReserved(key.credentialId())));
		assertEquals(user, users.findById(user.id()).orElseThrow());
	}

	@Test
	void testRoundTripRestartUsageAndImmutableBinding() {
		var user = user();
		var access = access(user);
		var handle = service.userHandle(access);
		var key = credential(handle);
		service.register(access, key);
		reopen();
		assertEquals(handle, service.userHandle(access));
		assertEquals(key, transaction.execute(() -> credentials.findActiveById(key.credentialId()).orElseThrow()));
		assertThrows(PasskeyStorageException.class, () -> service.register(access, key));
		var other = access(user());
		service.userHandle(other);
		assertThrows(PasskeyStorageException.class, () -> service.register(other, key));
		service.authenticate(key.credentialId(), handle, stored -> {
			assertEquals(key.publicKey(), stored.publicKey());
			assertEquals(key.attestationObject(), stored.attestationObject());
			return new VerifiedUsage(1, true, true);
		});
		var used = transaction.execute(() -> credentials.findActiveById(key.credentialId()).orElseThrow());
		assertEquals(1, used.signatureCount());
		assertEquals(NOW, used.lastUsedAt());
		assertEquals(1, used.version());
		assertTrue(used.backupState());
		assertFalse(transaction.execute(() -> credentials.updateUsage(key.credentialId(), 0, 2, true, false, NOW)));
		service.rename(access, key.credentialId(), "Phone");
		assertEquals("Phone", service.list(access).getFirst().label());
		transaction.execute(() -> users.save(new HttpUser(user.id(), "renamed" + user.username(),
				user.passwordHash(), true, user.roles(), user.sessionRevision())));
		assertEquals(handle, service.userHandle(access));
		assertEquals(user.id(), service.authenticate(key.credentialId(), handle,
				stored -> new VerifiedUsage(1, true, true)).id());
	}

	@Test
	void testPasswordResetAndDisableKeepKeysButRevokeBrowserAccessImmediately() {
		var user = user();
		var access = access(user);
		var key = credential(service.userHandle(access));
		service.register(access, key);
		var administration = new UserAdministrationService(users, raw -> hash, transaction);
		administration.resetPassword(user.id(), "new-disposable-password");
		assertThrows(PasskeyStorageException.class, () -> service.list(access));
		assertEquals(1, service.authenticate(key.credentialId(), key.userHandle(),
				stored -> new VerifiedUsage(0, true, false)).sessionRevision());
		administration.setEnabled(-1, user.id(), false);
		assertThrows(PasskeyStorageException.class, () -> service.authenticate(key.credentialId(), key.userHandle(),
				stored -> { throw new AssertionError("Disabled account must not reach verifier"); }));
		assertTrue(transaction.execute(() -> credentials.findActiveById(key.credentialId()).isPresent()));
	}

	@Test
	void testRevokeReservesIdentifierAndRollsBackTogetherWithSessionRevision() {
		var user = user();
		var access = access(user);
		var key = credential(service.userHandle(access));
		service.register(access, key);
		assertThrows(IllegalStateException.class, () -> transaction.execute(() -> {
			assertTrue(credentials.revoke(key.credentialId(), 0, NOW));
			users.save(new HttpUser(user.id(), user.username(), hash, true, user.roles(), 1));
			throw new IllegalStateException("Simulated failure before commit");
		}));
		assertEquals(0, users.findById(user.id()).orElseThrow().sessionRevision());
		assertEquals(1, service.list(access).size());
		service.revoke(access, key.credentialId());
		assertEquals(1, users.findById(user.id()).orElseThrow().sessionRevision());
		assertTrue(transaction.execute(() -> credentials.isCredentialIdReserved(key.credentialId())));
		assertFalse(transaction.execute(() -> credentials.findActiveById(key.credentialId()).isPresent()));
		assertThrows(PasskeyStorageException.class,
				() -> service.register(new PasskeyAccess(user.id(), 1, NOW, null), key));
		assertMaterialCleared(key);
	}

	@Test
	void testAccountDeletionPurgesMaterialPreservesReservationsAndExistingLifecycleRules() {
		var user = user();
		var key = credential(service.userHandle(access(user)));
		service.register(access(user), key);
		var administration = new UserAdministrationService(users, raw -> hash, transaction);
		assertThrows(nl.tufa.poc.bme680.identity.application.UserManagementException.class,
				() -> administration.delete(user.id(), user.id()));
		administration.delete(-1, user.id());
		assertTrue(users.isUsernameReserved(user.username()));
		assertTrue(users.findById(user.id()).isEmpty());
		assertTrue(transaction.execute(() -> credentials.findAccountId(key.userHandle()).isEmpty()));
		assertTrue(transaction.execute(() -> credentials.isCredentialIdReserved(key.credentialId())));
		assertMaterialCleared(key);
		reopen();
		assertThrows(PasskeyStorageException.class, () -> service.authenticate(key.credentialId(), key.userHandle(),
				stored -> { throw new AssertionError("Deleted credential must not reach verifier"); }));
		// Even a direct account delete leaves its old handle unbound, never reassigned.
		var direct = user();
		var directHandle = service.userHandle(access(direct));
		users.delete(direct.id());
		assertTrue(transaction.execute(() -> credentials.findAccountId(directHandle).isEmpty()));
	}

	@Test
	void testDatabaseRejectsDuplicateHandlesAndUnknownAccountBindings() {
		var user = user();
		var handle = service.userHandle(access(user));
		var other = user();
		assertThrows(DataAccessException.class, () -> transaction.execute(() -> {
			credentials.insertUserHandle(other.id(), handle, NOW);
			return null;
		}));
		byte[] unknown = new byte[32];
		new java.security.SecureRandom().nextBytes(unknown);
		assertThrows(DataAccessException.class, () -> transaction.execute(() -> {
			credentials.insertUserHandle(-1, new PasskeyBytes(unknown), NOW);
			return null;
		}));
		assertEquals(handle, service.userHandle(access(user)));
	}

	@Test
	void testConcurrentRegistrationHonoursLimitAndDuplicateIdIsNeverUpserted() throws Exception {
		var user = user();
		var access = access(user);
		var handle = service.userHandle(access);
		for (int index = 0; index < 9; index++) {
			service.register(access, credential(handle));
		}
		var gate = new CountDownLatch(1);
		var outcomes = new ArrayList<java.util.concurrent.Future<Boolean>>();
		try (var pool = Executors.newFixedThreadPool(2)) {
			for (int index = 0; index < 2; index++) {
				var key = credential(handle);
				outcomes.add(pool.submit(() -> {
					assertTrue(gate.await(10, TimeUnit.SECONDS));
					try {
						service.register(access, key);
						return true;
					} catch (PasskeyStorageException expected) {
						return false;
					}
				}));
			}
			gate.countDown();
			int successes = 0;
			for (var outcome : outcomes) {
				if (outcome.get(20, TimeUnit.SECONDS)) {
					successes++;
				}
			}
			assertEquals(1, successes);
		}
		assertEquals(10, service.list(access).size());
		var key = transaction.execute(() -> credentials.findActive(user.id()).getFirst());
		assertThrows(DataAccessException.class, () -> transaction.execute(() -> {
			credentials.insert(key);
			return null;
		}));
	}

	@Test
	void testInFlightUsageSerializesWithRevocationAndCannotResurrectKey() throws Exception {
		var user = user();
		var access = access(user);
		var key = credential(service.userHandle(access));
		service.register(access, key);
		var verifying = new CountDownLatch(1);
		var finishVerification = new CountDownLatch(1);
		try (var pool = Executors.newFixedThreadPool(2)) {
			var use = pool.submit(() -> service.authenticate(key.credentialId(), key.userHandle(), stored -> {
				verifying.countDown();
				await(finishVerification);
				return new VerifiedUsage(1, true, false);
			}));
			assertTrue(verifying.await(10, TimeUnit.SECONDS));
			var revoke = pool.submit(() -> service.revoke(access, key.credentialId()));
			finishVerification.countDown();
			var principal = use.get(20, TimeUnit.SECONDS);
			revoke.get(20, TimeUnit.SECONDS);
			assertTrue(principal.sessionRevision() < users.findById(user.id()).orElseThrow().sessionRevision());
		} finally {
			finishVerification.countDown();
		}
		assertFalse(transaction.execute(() -> credentials.updateUsage(key.credentialId(), 1, 2, true, false, NOW)));
		assertThrows(PasskeyStorageException.class,
				() -> service.authenticate(key.credentialId(), key.userHandle(), stored -> new VerifiedUsage(2, true, false)));
	}

	private void assertMaterialCleared(PasskeyCredential key) {
		try (var connection = database.dataSource().getConnection();
				var statement = connection.prepareStatement("""
						SELECT public_key IS NULL AND attestation_object IS NULL AND attestation_client_data_json IS NULL
						AND label IS NULL AND revoked_at IS NOT NULL FROM passkey_credential WHERE credential_id = ?
						""")) {
			statement.setBytes(1, key.credentialId().bytes());
			try (var rows = statement.executeQuery()) {
				assertTrue(rows.next());
				assertTrue(rows.getBoolean(1));
			}
		} catch (java.sql.SQLException failure) {
			throw new AssertionError("Disposable passkey cleanup check failed", failure);
		}
	}

	private HttpUser user() {
		return users.save(new HttpUser(null, "pk" + UUID.randomUUID().toString().replace("-", ""),
				hash, true, Set.of(Role.USER)));
	}

	private static PasskeyAccess access(HttpUser user) {
		return new PasskeyAccess(user.id(), user.sessionRevision(), NOW, null);
	}

	private static PasskeyCredential credential(PasskeyBytes handle) {
		return PasskeyCredential.builder().credentialId(new PasskeyBytes(UUID.randomUUID().toString().getBytes(
				java.nio.charset.StandardCharsets.US_ASCII))).userHandle(handle)
				.publicKey(new PasskeyBytes(new byte[4096])).attestationObject(new PasskeyBytes(new byte[32768]))
				.attestationClientDataJson(new PasskeyBytes(new byte[8192])).transports(Set.of("internal", "hybrid"))
				.label("Disposable 📱").uvInitialized(true).backupEligible(true).createdAt(NOW).build();
	}

	private static void await(CountDownLatch latch) {
		try {
			assertTrue(latch.await(10, TimeUnit.SECONDS));
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new AssertionError(interrupted);
		}
	}

	private void reopen() {
		if (context != null) {
			context.close();
		}
		context = new SpringApplicationBuilder(Configuration.class).web(WebApplicationType.NONE)
				.initializers(application -> TestPropertyValues.of(database.springProperties()).applyTo(application)).run();
		users = context.getBean(HttpUserRepository.class);
		credentials = context.getBean(PasskeyRepository.class);
		transaction = context.getBean(UserAdministrationTransaction.class);
		var random = new java.security.SecureRandom();
		Supplier<PasskeyBytes> generator = () -> {
			byte[] value = new byte[32];
			random.nextBytes(value);
			return new PasskeyBytes(value);
		};
		service = new PasskeyStorageService(users, credentials, transaction, generator, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = HttpUserEntity.class)
	@EnableJpaRepositories(basePackageClasses = SpringDataHttpUserRepository.class)
	@Import({JpaHttpUserRepositoryAdapter.class, JpaPasskeyRepositoryAdapter.class, JpaUserAdministrationTransaction.class,
			JdbcPasskeyFeatureRepository.class})
	static class Configuration {
	}
}
