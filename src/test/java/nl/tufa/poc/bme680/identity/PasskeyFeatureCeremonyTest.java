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
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyException;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginLibrary;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationLibrary;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRegistrationSettings;

/** Availability/revision policy only: no signatures, protocol attacks or network. */
class PasskeyFeatureCeremonyTest {
	private static final String RP = PasskeyRegistrationSettings.RP_ID;
	private static final String ORIGIN = PasskeyRegistrationSettings.CANONICAL_ORIGIN;
	private final AtomicReference<PasskeyFeatures> features = new AtomicReference<>(new PasskeyFeatures(true, true, 4));
	private final PasskeyCeremonyStore<Object> ceremonies = new PasskeyCeremonyStore<>(Clock.systemUTC());
	private final HttpUserRepository users = mock(HttpUserRepository.class);
	private final PasskeyRepository credentials = mock(PasskeyRepository.class);
	private final PasskeyBytes session = new PasskeyBytes(new byte[32]);
	private final PasskeyStorageService storage = new PasskeyStorageService(users, credentials,
			new UserAdministrationTransaction() {
				@Override
				public <T> T execute(Supplier<T> work) {
					return work.get();
				}
			}, () -> session, Clock.systemUTC());
	private final PasskeyRegistrationJson json = new PasskeyRegistrationJson();
	private final PasskeyRegistrationCoordinator registration = new PasskeyRegistrationCoordinator(storage, ceremonies,
			new PasskeyRegistrationLibrary(RP, ORIGIN), json, RP, ORIGIN, features::get);
	private final PasskeyLoginCoordinator login = new PasskeyLoginCoordinator(storage, ceremonies,
			new PasskeyLoginLibrary(RP, ORIGIN), json, RP, ORIGIN, features::get);

	@Test
	void testAnonymousOptionsReadCurrentFlagAndStampConfigurationRevision() {
		var start = login.begin(session);
		assertEquals(4, ceremonies.consume(start.binding()).configurationRevision());
		features.set(new PasskeyFeatures(true, false, 5));
		assertThrows(PasskeyCeremonyException.class, () -> login.begin(session));
		assertEquals(0, ceremonies.pendingCount());
	}

	@Test
	void testOldRegistrationCannotResumeAfterDisableAndReenable() {
		var hash = new PasswordHash("{bcrypt}$2a$10$" + "a".repeat(53));
		when(users.findById(7)).thenReturn(Optional.of(new HttpUser(7L, "owner", hash, true, Set.of(Role.USER), 3)));
		when(credentials.findUserHandle(7)).thenReturn(Optional.of(session));
		when(credentials.findActive(7)).thenReturn(List.of());
		var access = new PasskeyAccess(7, 3, Instant.now(), null);
		var start = registration.begin(access, session, "Own fixture");
		features.set(new PasskeyFeatures(false, true, 5));
		assertThrows(PasskeyCeremonyException.class, () -> registration.begin(access, session, "Own fixture"));
		features.set(new PasskeyFeatures(true, true, 6));
		// Revision mismatch is decided before any response parsing or library verification.
		assertThrows(PasskeyCeremonyException.class,
				() -> registration.finish(access, start.binding(), "", () -> true));
		assertEquals(0, ceremonies.pendingCount());
		verify(credentials, never()).insert(any());
	}
}
