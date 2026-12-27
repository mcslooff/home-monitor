package nl.tufa.poc.bme680.identity.application;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;

/** Separate password confirmation; ordinary session traffic never refreshes this proof. */
@RequiredArgsConstructor
public class PasskeyReauthenticationService {
	private final HttpUserRepository users;
	private final PasswordVerifier passwords;
	private final UserAdministrationTransaction transaction;
	private final Clock clock;

	public PasskeyAccess confirmPassword(long accountId, long sessionRevision, String password) {
		requirePasswordInput(password);
		return transaction.execute(() -> {
			var user = users.findById(accountId).orElseThrow(PasskeyStorageException::new);
			if (!user.enabled() || user.sessionRevision() != sessionRevision
					|| !(user.roles().contains(Role.USER) || user.roles().contains(Role.ADMIN))
					|| !passwords.matches(password, user.passwordHash())) {
				throw new PasskeyStorageException();
			}
			return new PasskeyAccess(user.id(), user.sessionRevision(), clock.instant(), null);
		});
	}

	static void requirePasswordInput(String password) {
		if (password == null || password.isBlank() || password.length() > 72
				|| password.getBytes(StandardCharsets.UTF_8).length > 72 || password.indexOf('\0') >= 0) {
			throw new PasskeyStorageException();
		}
	}
}
