package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.identity.application.PasskeyFeatureService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyFeatureRepository;

class PasskeyFeatureServiceTest {
	private final PasskeyFeatureRepository repository = mock(PasskeyFeatureRepository.class);
	private final HttpUserRepository users = mock(HttpUserRepository.class);
	private final PasswordVerifier passwords = mock(PasswordVerifier.class);
	private final PasswordHash hash = new PasswordHash("{bcrypt}$2a$10$" + "a".repeat(53));
	private final HttpUser admin = new HttpUser(1L, "admin", hash, true, Set.of(Role.ADMIN), 3);
	private final PasskeyFeatureService service = new PasskeyFeatureService(repository, users, passwords,
			new UserAdministrationTransaction() {
				@Override
				public <T> T execute(Supplier<T> work) {
					return work.get();
				}
			});

	@BeforeEach
	void prepare() {
		when(repository.find()).thenReturn(Optional.of(new PasskeyFeatures(false, false, 0)));
		when(users.findById(1)).thenReturn(Optional.of(admin));
		when(passwords.matches("current-password", hash)).thenReturn(true);
	}

	@Test
	void testBootstrapSeedsOnlyAnAbsentConfiguration() {
		service.initialize(true, true);
		verify(repository, never()).insert(any());
		when(repository.find()).thenReturn(Optional.empty());
		service.initialize(false, true);
		verify(repository).insert(new PasskeyFeatures(false, true, 0));
	}

	@Test
	void testIndependentFlagsUseOneRevisionAndNeverWriteAccounts() {
		when(repository.update(0, new PasskeyFeatures(true, false, 1))).thenReturn(true);
		assertEquals(new PasskeyFeatures(true, false, 1),
				service.change(1, 3, "current-password", 0, true, false));
		when(repository.find()).thenReturn(Optional.of(new PasskeyFeatures(false, true, 2)));
		assertFalse(service.registrationEnabled());
		assertTrue(service.loginEnabled());
		verify(users, never()).save(any());
	}

	@Test
	void testNoOpDoesNotInvalidatePendingCeremonies() {
		assertEquals(new PasskeyFeatures(false, false, 0),
				service.change(1, 3, "current-password", 0, false, false));
		verify(repository, never()).update(anyLong(), any());
	}

	@Test
	void testActorRequiresCurrentAdminStatusRevisionAndPassword() {
		for (var actor : List.of(
				new HttpUser(1L, "admin", hash, false, Set.of(Role.ADMIN), 3),
				new HttpUser(1L, "admin", hash, true, Set.of(Role.USER), 3),
				new HttpUser(1L, "admin", hash, true, Set.of(Role.ADMIN), 4))) {
			when(users.findById(1)).thenReturn(Optional.of(actor));
			assertThrows(PasskeyStorageException.class,
					() -> service.change(1, 3, "current-password", 0, true, true));
		}
		when(users.findById(1)).thenReturn(Optional.of(admin));
		assertThrows(PasskeyStorageException.class, () -> service.change(1, 3, "wrong", 0, true, true));
		assertThrows(PasskeyStorageException.class, () -> service.change(1, 3, "x".repeat(73), 0, true, true));
		verify(repository, never()).update(anyLong(), any());
	}

	@Test
	void testStalePageAndLostCompareAndSetCannotOverwriteAnotherChoice() {
		assertThrows(UserManagementException.class,
				() -> service.change(1, 3, "current-password", 9, true, true));
		assertThrows(UserManagementException.class,
				() -> service.change(1, 3, "current-password", 0, true, true));
		verify(repository).update(0, new PasskeyFeatures(true, true, 1));
	}

	@Test
	void testMissingOrUnavailableSettingsDisableOnlyPasskeyAvailability() {
		when(repository.find()).thenReturn(Optional.empty());
		assertThrows(PasskeyFeatureService.Unavailable.class, service::current);
		assertFalse(service.registrationEnabled());
		assertFalse(service.loginEnabled());
		when(repository.find()).thenThrow(new IllegalStateException("disposable failure"));
		assertThrows(PasskeyFeatureService.Unavailable.class, service::current);
		assertFalse(service.registrationEnabled());
		assertFalse(service.loginEnabled());
	}
}
