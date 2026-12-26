package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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

import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService.VerifiedUsage;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRecordMapper;

class PasskeyStorageServiceTest {
	private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
	private final HttpUserRepository users = mock(HttpUserRepository.class);
	private final PasskeyRepository credentials = mock(PasskeyRepository.class);
	private final PasskeyBytes handle = new PasskeyBytes(new byte[32]);
	private final PasskeyBytes id = new PasskeyBytes(new byte[] {1, 2});
	private final PasskeyAccess access = new PasskeyAccess(7, 3, NOW.minusSeconds(1), null);
	private final PasskeyStorageService service = new PasskeyStorageService(users, credentials,
			new UserAdministrationTransaction() {
				@Override
				public <T> T execute(Supplier<T> work) {
					return work.get();
				}
			}, () -> handle, Clock.fixed(NOW, ZoneOffset.UTC));

	@BeforeEach
	void prepareOwnAccount() {
		when(users.findById(7)).thenReturn(Optional.of(new HttpUser(7L, "owner", null, true, Set.of(Role.USER), 3)));
		when(credentials.findUserHandle(7)).thenReturn(Optional.of(handle));
		when(credentials.findActiveById(id)).thenReturn(Optional.of(credential()));
		when(credentials.findAccountId(handle)).thenReturn(Optional.of(7L));
		when(credentials.findActive(7)).thenReturn(List.of(credential()));
	}

	@Test
	void testStableHandleAndImmutableBoundedBinaryAndLibraryMetadata() {
		assertEquals(handle, service.userHandle(access));
		verify(credentials, never()).insertUserHandle(org.mockito.ArgumentMatchers.anyLong(), any(), any());
		byte[] source = {7};
		var bytes = new PasskeyBytes(source);
		source[0] = 8;
		bytes.bytes()[0] = 9;
		assertEquals(7, bytes.bytes()[0]);
		assertFalse(bytes.toString().contains(bytes.base64Url()));
		assertThrows(IllegalArgumentException.class, () -> new PasskeyBytes(new byte[32769]));
		var library = PasskeyRecordMapper.toLibrary(credential());
		assertEquals(credential(), PasskeyRecordMapper.fromRegistration(library));
		assertThrows(IllegalArgumentException.class, () -> credential().toBuilder().label("bad\nlabel").build());
		assertThrows(IllegalArgumentException.class, () -> credential().toBuilder().label("😀".repeat(65)).build());
		assertEquals("😀".repeat(64), credential().toBuilder().label("😀".repeat(64)).build().label());
		assertThrows(IllegalArgumentException.class, () -> credential().toBuilder().transports(Set.of("unknown")).build());
	}

	@Test
	void testFirstHandleAndRegistrationUseServerOwnedLifecycleTime() {
		when(credentials.findUserHandle(7)).thenReturn(Optional.empty());
		assertEquals(handle, service.userHandle(access));
		verify(credentials).insertUserHandle(7, handle, NOW);
		when(credentials.findUserHandle(7)).thenReturn(Optional.of(handle));
		service.register(access, credential().toBuilder().createdAt(NOW.minusSeconds(30)).build());
		var saved = ArgumentCaptor.forClass(PasskeyCredential.class);
		verify(credentials).insert(saved.capture());
		assertEquals(NOW, saved.getValue().createdAt());
		assertEquals(handle, saved.getValue().userHandle());
	}

	@Test
	void testManagementRequiresCurrentActiveBrowserAccountAndFreshOwnProof() {
		assertThrows(PasskeyStorageException.class,
				() -> service.list(new PasskeyAccess(7, 2, NOW, null)));
		assertThrows(PasskeyStorageException.class,
				() -> service.list(new PasskeyAccess(7, 3, NOW.minusSeconds(300), null)));
		assertThrows(PasskeyStorageException.class,
				() -> service.list(new PasskeyAccess(7, 3, NOW.plusSeconds(1), null)));
		when(users.findById(7)).thenReturn(Optional.of(new HttpUser(7L, "owner", null, false, Set.of(Role.USER), 3)));
		assertThrows(PasskeyStorageException.class, () -> service.list(access));
		when(users.findById(7)).thenReturn(Optional.of(new HttpUser(7L, "owner", null, true, Set.of(Role.SENSOR), 3)));
		assertThrows(PasskeyStorageException.class, () -> service.list(access));
		when(users.findById(7)).thenReturn(Optional.empty());
		assertThrows(PasskeyStorageException.class, () -> service.list(access));
	}

	@Test
	void testRegistrationNeverRebindsReservedCredentialsOrExceedsAccountLimit() {
		when(credentials.isCredentialIdReserved(id)).thenReturn(true);
		assertThrows(PasskeyStorageException.class, () -> service.register(access, credential()));
		when(credentials.isCredentialIdReserved(id)).thenReturn(false);
		when(credentials.findActive(7)).thenReturn(java.util.Collections.nCopies(10, credential()));
		assertThrows(PasskeyStorageException.class, () -> service.register(access, credential()));
		when(credentials.findActive(7)).thenReturn(List.of());
		byte[] otherHandle = new byte[32];
		otherHandle[0] = 1;
		assertThrows(PasskeyStorageException.class, () -> service.register(access,
				credential().toBuilder().userHandle(new PasskeyBytes(otherHandle)).build()));
	}

	@Test
	void testOwnRenameAndLastKeyRevocationPolicyWithoutRoleEscalation() {
		when(credentials.findUserHandle(7)).thenReturn(Optional.of(new PasskeyBytes(new byte[31])));
		assertThrows(PasskeyStorageException.class, () -> service.rename(access, id, "Other"));
		when(credentials.findUserHandle(7)).thenReturn(Optional.of(handle));
		assertThrows(PasskeyStorageException.class, () -> service.revoke(
				new PasskeyAccess(7, 3, NOW, id), id));
		verify(users, never()).save(any());
		when(credentials.revoke(id, 0, NOW)).thenReturn(true);
		service.revoke(access, id);
		var saved = ArgumentCaptor.forClass(HttpUser.class);
		verify(users).save(saved.capture());
		assertEquals(4, saved.getValue().sessionRevision());
		assertEquals(Set.of(Role.USER), saved.getValue().roles());
	}

	@Test
	void testAuthenticationUsesCurrentStateAndPropagatesFailuresWithoutUsageWrite() {
		assertThrows(PasskeyStorageException.class,
				() -> service.authenticate(id, new PasskeyBytes(new byte[31]), record -> new VerifiedUsage(1, true, false)));
		assertThrows(IllegalStateException.class,
				() -> service.authenticate(id, handle, record -> { throw new IllegalStateException("Verifier unavailable"); }));
		when(users.findById(7)).thenThrow(new IllegalStateException("Store unavailable"));
		assertThrows(IllegalStateException.class,
				() -> service.authenticate(id, handle, record -> new VerifiedUsage(1, true, false)));
		verify(credentials, never()).updateUsage(any(), org.mockito.ArgumentMatchers.anyLong(),
				org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyBoolean(),
				org.mockito.ArgumentMatchers.anyBoolean(), any());
	}

	@Test
	void testVerifiedUsageUpdatesOnlyMutableMetadataAndRejectsStaleWrite() {
		assertThrows(PasskeyStorageException.class,
				() -> service.authenticate(id, handle, record -> new VerifiedUsage(1, true, true)));
		when(credentials.updateUsage(id, 0, 1, true, true, NOW)).thenReturn(true);
		assertEquals(7, service.authenticate(id, handle, record -> new VerifiedUsage(1, true, true)).id());
		assertNotEquals(credential().credentialId(), handle);
	}

	@Test
	void testLoginCannotUseInactiveCredentialsOrAccountsOrSensorOnlyRoles() {
		when(credentials.findActiveById(id)).thenReturn(Optional.empty());
		assertThrows(PasskeyStorageException.class, () -> service.authenticate(id, handle,
				record -> { throw new AssertionError("Inactive credential must not reach verification"); }));
		when(credentials.findActiveById(id)).thenReturn(Optional.of(credential()));
		for (HttpUser account : List.of(
				new HttpUser(7L, "owner", null, false, Set.of(Role.USER), 4),
				new HttpUser(7L, "owner", null, true, Set.of(Role.SENSOR), 4))) {
			when(users.findById(7)).thenReturn(Optional.of(account));
			assertThrows(PasskeyStorageException.class, () -> service.authenticate(id, handle,
					record -> { throw new AssertionError("Ineligible account must not reach verification"); }));
		}
		when(users.findById(7)).thenReturn(Optional.empty());
		assertThrows(PasskeyStorageException.class, () -> service.authenticate(id, handle,
				record -> { throw new AssertionError("Deleted account must not reach verification"); }));
	}

	private PasskeyCredential credential() {
		return PasskeyCredential.builder().credentialId(id).userHandle(handle).publicKey(new PasskeyBytes(new byte[] {3}))
				.attestationObject(new PasskeyBytes(new byte[] {4}))
				.attestationClientDataJson(new PasskeyBytes(new byte[] {5})).transports(Set.of("internal", "hybrid"))
				.uvInitialized(true).backupEligible(true).label("Test key").createdAt(NOW).build();
	}
}
