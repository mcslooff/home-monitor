package nl.tufa.poc.bme680.identity.application;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyFeatureRepository;

@RequiredArgsConstructor
public class PasskeyFeatureService {
	private final PasskeyFeatureRepository features;
	private final HttpUserRepository users;
	private final PasswordVerifier passwords;
	private final UserAdministrationTransaction transaction;

	/** Bootstrap flags seed only an absent row; they never overwrite an admin choice. */
	public void initialize(boolean registrationEnabled, boolean loginEnabled) {
		transaction.execute(() -> {
			if (features.find().isEmpty()) {
				features.insert(new PasskeyFeatures(registrationEnabled, loginEnabled, 0));
			}
			return null;
		});
	}

	/** Read durable state each time. No cached enabled value or fail-open fallback. */
	public PasskeyFeatures current() {
		try {
			return features.find().orElseThrow(Unavailable::new);
		} catch (Unavailable failure) {
			throw failure;
		} catch (RuntimeException failure) {
			throw new Unavailable(failure);
		}
	}

	/** Unavailable configuration must not take password login/navigation down. */
	public boolean registrationEnabled() {
		try {
			return current().registrationEnabled();
		} catch (Unavailable failure) {
			return false;
		}
	}

	public boolean loginEnabled() {
		try {
			return current().loginEnabled();
		} catch (Unavailable failure) {
			return false;
		}
	}

	/** Actor ID/revision are supplied exclusively from the checked server session. */
	public PasskeyFeatures change(long actorId, long actorRevision, String password, long expectedRevision,
			boolean registrationEnabled, boolean loginEnabled) {
		PasskeyReauthenticationService.requirePasswordInput(password);
		return transaction.execute(() -> {
			var actor = users.findById(actorId).orElseThrow(PasskeyStorageException::new);
			if (!actor.enabled() || !actor.roles().contains(Role.ADMIN) || actor.sessionRevision() != actorRevision
					|| !passwords.matches(password, actor.passwordHash())) {
				throw new PasskeyStorageException();
			}
			var before = current();
			if (before.revision() != expectedRevision) {
				throw conflict();
			}
			if (before.registrationEnabled() == registrationEnabled && before.loginEnabled() == loginEnabled) {
				return before;
			}
			var after = new PasskeyFeatures(registrationEnabled, loginEnabled, Math.incrementExact(before.revision()));
			if (!features.update(expectedRevision, after)) {
				throw conflict();
			}
			return after;
		});
	}

	private static UserManagementException conflict() {
		return new UserManagementException(UserManagementException.Reason.CONFLICT, "Passkey settings changed");
	}

	public static final class Unavailable extends RuntimeException {
		public Unavailable() {
			super("Passkey settings unavailable");
		}

		public Unavailable(Throwable cause) {
			super("Passkey settings unavailable", cause);
		}
	}
}
