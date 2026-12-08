package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Set;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.infrastructure.web.UserRequests;
import nl.tufa.poc.bme680.security.WebSecurity;

class UserAdministrationServiceTest {
	private final HttpUserRepository repository = mock(HttpUserRepository.class);

	private UserAdministrationService service() {
		var passwordEncoder = new WebSecurity().passwordEncoder();
		return new UserAdministrationService(repository, raw -> new PasswordHash(passwordEncoder.encode(raw)),
				new UserAdministrationTransaction() {
					@Override
					public <T> T execute(Supplier<T> work) {
						return work.get();
					}
				});
	}

	@Test
	void testDetailReturnsOnlySafeSummaryAndUnknownAccountIsNotFound() {
		var hash = new PasswordHash(new WebSecurity().passwordEncoder().encode("test-original-secret"));
		when(repository.findById(7L)).thenReturn(Optional.of(
				new HttpUser(7L, "sensor", hash, true, Set.of(Role.USER, Role.SENSOR))));
		var summary = service().get(7L);
		assertEquals(Set.of(Role.USER, Role.SENSOR), summary.roles());
		assertEquals("sensor", summary.username());
		assertFalse(summary.toString().contains(hash.encoded()));
		assertEquals(UserManagementException.Reason.NOT_FOUND,
				assertThrows(UserManagementException.class, () -> service().get(8L)).reason());
	}

	@Test
	void testBootstrapRequiresExplicitCredentialsAndNeverResetsAnInitializedStore() {
		var service = service();
		assertThrows(UserManagementException.class, () -> service.bootstrap("", ""));
		assertThrows(UserManagementException.class, () -> service.bootstrap("operator", ""));
		verify(repository, never()).save(any());
		service.bootstrap("operator", "test-bootstrap-secret");
		var captor = ArgumentCaptor.forClass(HttpUser.class);
		verify(repository).save(captor.capture());
		HttpUser admin = captor.getValue();
		assertEquals(Set.of(Role.ADMIN), admin.roles());
		assertTrue(admin.enabled());
		assertTrue(new WebSecurity().passwordEncoder().matches("test-bootstrap-secret", admin.passwordHash().encoded()));
		when(repository.count()).thenReturn(1L);
		when(repository.countEnabledAdministrators()).thenReturn(1L);
		service.bootstrap("another-operator", "other-bootstrap-secret");
		service.bootstrap("", "");
		verify(repository, times(1)).save(any());
		when(repository.countEnabledAdministrators()).thenReturn(0L);
		assertThrows(UserManagementException.class, () -> service.bootstrap("new-admin", "test-bootstrap-secret"));
	}

	@Test
	void testValidatesBcryptByteLimitAndRedactsCredentialDtos() {
		String tooManyUtf8Bytes = "é".repeat(40);
		assertThrows(UserManagementException.class, () ->
				service().create("user", tooManyUtf8Bytes, true, Set.of(Role.USER)));
		assertThrows(UserManagementException.class, () ->
				service().create("user", "test-valid-secret", true, Set.of()));
		var request = new UserRequests.Create("user", "test-valid-secret", true, Set.of(Role.USER));
		assertFalse(request.toString().contains("test-valid-secret"));
		assertFalse(new UserRequests.Password("test-valid-secret").toString().contains("test-valid-secret"));
		verify(repository, never()).save(any());
	}

	@Test
	void testSelfProtectionAlsoAppliesWithAnotherEnabledAdministrator() {
		var hash = new PasswordHash(new WebSecurity().passwordEncoder().encode("test-original-secret"));
		var user = new HttpUser(7L, "operator", hash, true, Set.of(Role.ADMIN));
		when(repository.findById(7L)).thenReturn(Optional.of(user));
		when(repository.countEnabledAdministrators()).thenReturn(2L);
		var service = service();
		assertThrows(UserManagementException.class, () -> service.delete(7L, 7L));
		assertThrows(UserManagementException.class, () -> service.setEnabled(7L, 7L, false));
		assertThrows(UserManagementException.class, () -> service.changeRoles(7L, 7L, Set.of(Role.USER)));
		verify(repository, never()).delete(7L);
		verify(repository, never()).reserveUsername(any());
		verify(repository, never()).save(any());
		service.resetPassword(7L, "test-replacement-secret");
		verify(repository).save(any());
	}

	@Test
	void testLastEnabledAdministratorDeleteLockAndDemoteAndMissingAccount() {
		var hash = new PasswordHash(new WebSecurity().passwordEncoder().encode("test-original-secret"));
		when(repository.findById(7L)).thenReturn(Optional.of(
				new HttpUser(7L, "operator", hash, true, Set.of(Role.ADMIN))));
		when(repository.countEnabledAdministrators()).thenReturn(1L);
		var service = service();
		assertThrows(UserManagementException.class, () -> service.delete(99L, 7L));
		assertThrows(UserManagementException.class, () -> service.setEnabled(99L, 7L, false));
		assertThrows(UserManagementException.class, () -> service.changeRoles(99L, 7L, Set.of(Role.USER)));
		assertEquals(UserManagementException.Reason.NOT_FOUND,
				assertThrows(UserManagementException.class, () -> service.delete(99L, 8L)).reason());
		verify(repository, never()).reserveUsername(any());
		when(repository.findById(7L)).thenReturn(Optional.of(
				new HttpUser(7L, "operator", hash, false, Set.of(Role.ADMIN))));
		service.delete(99L, 7L);
		verify(repository).reserveUsername("operator");
		verify(repository).delete(7L);
	}

	@Test
	void testReservedNamesCannotBeCreatedOrBootstrapped() {
		when(repository.isUsernameReserved("retired")).thenReturn(true);
		var service = service();
		assertThrows(UserManagementException.class,
				() -> service.create("retired", "test-original-secret", true, Set.of(Role.USER)));
		assertThrows(UserManagementException.class, () -> service.bootstrap("retired", "test-original-secret"));
		verify(repository, never()).save(any());
	}

	@Test
	void testSessionRevisionChangesOnlyForStatusRolesAndEveryPasswordReset() {
		var hash = new PasswordHash(new WebSecurity().passwordEncoder().encode("test-original-secret"));
		var current = new AtomicReference<>(new HttpUser(7L, "sensor", hash, true, Set.of(Role.SENSOR)));
		when(repository.findById(7L)).thenAnswer(invocation -> Optional.of(current.get()));
		when(repository.save(any())).thenAnswer(invocation -> {
			current.set(invocation.getArgument(0));
			return current.get();
		});
		var service = service();
		service.setEnabled(99L, 7L, true);
		service.changeRoles(99L, 7L, Set.of(Role.SENSOR));
		assertEquals(0, current.get().sessionRevision());
		service.setEnabled(99L, 7L, false);
		assertEquals(1, current.get().sessionRevision());
		service.setEnabled(99L, 7L, true);
		assertEquals(2, current.get().sessionRevision());
		service.changeRoles(99L, 7L, Set.of(Role.USER));
		assertEquals(3, current.get().sessionRevision());
		service.setEnabled(99L, 7L, false);
		service.resetPassword(7L, "test-replacement-secret");
		assertEquals(5, current.get().sessionRevision());
		assertFalse(current.get().enabled());
		assertEquals(Set.of(Role.USER), current.get().roles());
		service.resetPassword(7L, "test-replacement-secret");
		assertEquals(6, current.get().sessionRevision());
		assertThrows(IllegalArgumentException.class,
				() -> new HttpUser(7L, "sensor", hash, true, Set.of(Role.SENSOR), -1));
	}
}
