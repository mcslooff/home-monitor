package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.identity.application.PasskeyReauthenticationService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;

class PasskeyReauthenticationServiceTest {
	private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
	private final HttpUserRepository users = mock(HttpUserRepository.class);
	private final PasswordVerifier passwords = mock(PasswordVerifier.class);
	private final PasskeyReauthenticationService service = new PasskeyReauthenticationService(users, passwords,
			new UserAdministrationTransaction() {
				@Override
				public <T> T execute(Supplier<T> work) {
					return work.get();
				}
			}, Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void testExplicitConfirmationProducesOnlyCurrentAccountEvidenceAndNoAccountMutation() {
		when(users.findById(7)).thenReturn(Optional.of(user(true, Set.of(Role.ADMIN), 3)));
		when(passwords.matches("test-confirmation", null)).thenReturn(true);
		var proof = service.confirmPassword(7, 3, "test-confirmation");
		assertEquals(7, proof.accountId());
		assertEquals(3, proof.sessionRevision());
		assertEquals(NOW, proof.verifiedAt());
		assertNull(proof.verifyingCredentialId());
		verify(users, never()).save(any());
	}

	@Test
	void testExistingSessionWrongPasswordStaleRevisionAndNonWebAccountsAreInsufficient() {
		when(users.findById(7)).thenReturn(Optional.of(user(true, Set.of(Role.USER), 3)));
		assertThrows(PasskeyStorageException.class, () -> service.confirmPassword(7, 3, "wrong-password"));
		when(passwords.matches("test-confirmation", null)).thenReturn(true);
		assertThrows(PasskeyStorageException.class, () -> service.confirmPassword(7, 2, "test-confirmation"));
		when(users.findById(7)).thenReturn(Optional.of(user(false, Set.of(Role.USER), 3)));
		assertThrows(PasskeyStorageException.class, () -> service.confirmPassword(7, 3, "test-confirmation"));
		when(users.findById(7)).thenReturn(Optional.of(user(true, Set.of(Role.SENSOR), 3)));
		assertThrows(PasskeyStorageException.class, () -> service.confirmPassword(7, 3, "test-confirmation"));
	}

	@Test
	void testUnavailableStoreAndOversizedPasswordCannotProduceEvidence() {
		assertThrows(PasskeyStorageException.class, () -> service.confirmPassword(7, 3, "é".repeat(37)));
		when(users.findById(7)).thenThrow(new IllegalStateException("Test store unavailable"));
		assertThrows(IllegalStateException.class, () -> service.confirmPassword(7, 3, "test-confirmation"));
		verify(passwords, never()).matches(any(), any());
	}

	private static HttpUser user(boolean enabled, Set<Role> roles, long revision) {
		return new HttpUser(7L, "owner", null, enabled, roles, revision);
	}
}
