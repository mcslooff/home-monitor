package nl.tufa.poc.bme680.identity.application;

import java.time.Clock;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.port.PasswordHasher;
import nl.tufa.poc.bme680.identity.application.port.PasswordVerifier;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;

/** Explicit recovery, never a hidden side effect of ordinary password reset. */
@RequiredArgsConstructor
public class CredentialRecoveryService {
	private final HttpUserRepository users;
	private final PasskeyRepository credentials;
	private final PasswordHasher passwords;
	private final PasswordVerifier verifier;
	private final UserAdministrationTransaction transaction;
	private final Clock clock;

	/** Actor ID/revision come from the checked server session, not a request DTO. */
	public void recover(long actorId, long actorRevision, String actorPassword,
			long targetId, String confirmedUsername, String newPassword) {
		PasskeyReauthenticationService.requirePasswordInput(actorPassword);
		UserAdministrationService.validatePassword(newPassword);
		transaction.execute(() -> {
			var actor = users.findById(actorId).orElseThrow(PasskeyStorageException::new);
			if (!actor.enabled() || !actor.roles().contains(Role.ADMIN) || actor.sessionRevision() != actorRevision
					|| !verifier.matches(actorPassword, actor.passwordHash())) {
				throw new PasskeyStorageException();
			}
			var target = users.findById(targetId).orElseThrow(PasskeyStorageException::new);
			if (!target.username().equals(confirmedUsername)
					|| !(target.roles().contains(Role.USER) || target.roles().contains(Role.ADMIN))) {
				throw new PasskeyStorageException();
			}
			var replacement = passwords.hash(newPassword);
			var revokedAt = clock.instant();
			for (var credential : credentials.findActive(targetId)) {
				if (!credentials.revoke(credential.credentialId(), credential.version(), revokedAt)) {
					throw new PasskeyStorageException();
				}
			}
			// Preserve disabled status and roles, including the last ADMIN. One revision
			// bump invalidates all prior sessions/proofs; do not nest lifecycle transactions.
			users.save(new HttpUser(target.id(), target.username(), replacement, target.enabled(), target.roles(),
					Math.incrementExact(target.sessionRevision())));
			return null;
		});
	}
}
