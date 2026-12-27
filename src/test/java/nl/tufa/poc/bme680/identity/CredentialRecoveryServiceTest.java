package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import nl.tufa.poc.bme680.identity.application.CredentialRecoveryService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.identity.application.port.PasswordHasher;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;

class CredentialRecoveryServiceTest {
	private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
	private final HttpUserRepository users = mock(HttpUserRepository.class);
	private final PasskeyRepository credentials = mock(PasskeyRepository.class);
	private final PasswordHasher passwords = mock(PasswordHasher.class);
	private final PasswordVerifier verifier = mock(PasswordVerifier.class);
	private final PasswordHash oldHash = new PasswordHash("{bcrypt}$2a$10$" + "a".repeat(53));
	private final PasswordHash newHash = new PasswordHash("{bcrypt}$2a$10$" + "b".repeat(53));
	private final HttpUser admin = new HttpUser(1L, "admin", oldHash, true, Set.of(Role.ADMIN), 3);
	private final HttpUser target = new HttpUser(2L, "owner", oldHash, false, Set.of(Role.USER, Role.SENSOR), 5);
	private final CredentialRecoveryService service = new CredentialRecoveryService(users, credentials, passwords,
			verifier, new UserAdministrationTransaction() {
				@Override
				public <T> T execute(Supplier<T> work) {
					return work.get();
				}
			}, Clock.fixed(NOW, ZoneOffset.UTC));

	@BeforeEach
	void prepare() {
		when(users.findById(1)).thenReturn(Optional.of(admin));
		when(users.findById(2)).thenReturn(Optional.of(target));
		when(verifier.matches("current-password", oldHash)).thenReturn(true);
		when(passwords.hash("replacement-password")).thenReturn(newHash);
		when(credentials.findActive(2)).thenReturn(List.of());
	}

	@Test
	void testRecoveryPreservesDisabledStatusRolesAndIdentityAndBumpsRevisionOnce() {
		var key = mock(PasskeyCredential.class);
		var id = new PasskeyBytes(new byte[]{1, 2});
		when(key.credentialId()).thenReturn(id);
		when(key.version()).thenReturn(7L);
		when(credentials.findActive(2)).thenReturn(List.of(key));
		when(credentials.revoke(id, 7, NOW)).thenReturn(true);
		service.recover(1, 3, "current-password", 2, "owner", "replacement-password");
		verify(credentials).revoke(id, 7, NOW);
		var saved = ArgumentCaptor.forClass(HttpUser.class);
		verify(users).save(saved.capture());
		assertEquals(new HttpUser(2L, "owner", newHash, false, target.roles(), 6), saved.getValue());
	}

	@Test
	void testActorMustStillBeActiveAdministratorWithCurrentRevisionAndPassword() {
		for (var actor : List.of(
				new HttpUser(1L, "admin", oldHash, false, Set.of(Role.ADMIN), 3),
				new HttpUser(1L, "admin", oldHash, true, Set.of(Role.USER), 3),
				new HttpUser(1L, "admin", oldHash, true, Set.of(Role.SENSOR), 3),
				new HttpUser(1L, "admin", oldHash, true, Set.of(Role.ADMIN), 4))) {
			when(users.findById(1)).thenReturn(Optional.of(actor));
			assertThrows(PasskeyStorageException.class,
					() -> service.recover(1, 3, "current-password", 2, "owner", "replacement-password"));
		}
		when(users.findById(1)).thenReturn(Optional.of(admin));
		assertThrows(PasskeyStorageException.class,
				() -> service.recover(1, 3, "wrong-password", 2, "owner", "replacement-password"));
		verify(users, never()).save(any());
		verify(credentials, never()).findActive(2);
	}

	@Test
	void testTargetBindingAndPasswordLimitsAreCheckedBeforeMutation() {
		assertThrows(PasskeyStorageException.class,
				() -> service.recover(1, 3, "current-password", 2, "different-owner", "replacement-password"));
		when(users.findById(2)).thenReturn(Optional.of(
				new HttpUser(2L, "owner", oldHash, true, Set.of(Role.SENSOR), 5)));
		assertThrows(PasskeyStorageException.class,
				() -> service.recover(1, 3, "current-password", 2, "owner", "replacement-password"));
		assertThrows(UserManagementException.class,
				() -> service.recover(1, 3, "current-password", 2, "owner", "too-short"));
		assertThrows(PasskeyStorageException.class,
				() -> service.recover(1, 3, "x".repeat(73), 2, "owner", "replacement-password"));
		verify(users, never()).save(any());
	}

	@Test
	void testFailedRevocationDoesNotWriteReplacementPasswordOrRevision() {
		var key = mock(PasskeyCredential.class);
		when(key.credentialId()).thenReturn(new PasskeyBytes(new byte[]{1}));
		when(credentials.findActive(2)).thenReturn(List.of(key));
		assertThrows(PasskeyStorageException.class,
				() -> service.recover(1, 3, "current-password", 2, "owner", "replacement-password"));
		verify(users, never()).save(any());
	}

	@Test
	void testOwnLastAdministratorRecoveryDoesNotRemoveOrCreateRoles() {
		when(credentials.findActive(1)).thenReturn(List.of());
		service.recover(1, 3, "current-password", 1, "admin", "replacement-password");
		verify(users).save(new HttpUser(1L, "admin", newHash, true, Set.of(Role.ADMIN), 4));
	}
}
