package nl.tufa.poc.bme680.identity.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository;

@RequiredArgsConstructor
public class PasskeyStorageService {
	private final HttpUserRepository users;
	private final PasskeyRepository credentials;
	private final UserAdministrationTransaction transaction;
	private final Supplier<PasskeyBytes> handles;
	private final Clock clock;

	public PasskeyBytes userHandle(PasskeyAccess access) {
		return transaction.execute(() -> {
			requireAccess(access);
			return credentials.findUserHandle(access.accountId()).orElseGet(() -> {
				PasskeyBytes handle = handles.get();
				if (handle.size() != 32) {
					throw new IllegalStateException("User handle generator must produce 32 bytes");
				}
				credentials.insertUserHandle(access.accountId(), handle, clock.instant());
				return handle;
			});
		});
	}

	public List<PasskeySummary> list(PasskeyAccess access) {
		return transaction.execute(() -> {
			requireAccess(access);
			return credentials.findActive(access.accountId()).stream().map(PasskeySummary::from).toList();
		});
	}

	/** Called only with output from successful library registration verification. */
	public void register(PasskeyAccess access, PasskeyCredential credential) {
		registerVerified(access, snapshot -> credential);
	}

	/** Generate options from a current own-account snapshot under the lifecycle lock. */
	public <T> T prepareRegistration(PasskeyAccess access, Function<RegistrationSnapshot, T> createOptions) {
		return transaction.execute(() -> {
			HttpUser user = requireAccess(access);
			PasskeyBytes handle = credentials.findUserHandle(user.id()).orElseGet(() -> {
				PasskeyBytes generated = handles.get();
				if (generated.size() != 32) {
					throw new IllegalStateException("User handle generator must produce 32 bytes");
				}
				credentials.insertUserHandle(user.id(), generated, clock.instant());
				return generated;
			});
			return createOptions.apply(registrationSnapshot(user, handle));
		});
	}

	/** Verification callback and insert commit together; do not nest lifecycle transactions. */
	public void registerVerified(PasskeyAccess access, Function<RegistrationSnapshot, PasskeyCredential> verify) {
		transaction.execute(() -> {
			HttpUser user = requireAccess(access);
			PasskeyBytes handle = credentials.findUserHandle(access.accountId()).orElseThrow(PasskeyStorageException::new);
			PasskeyCredential credential = verify.apply(registrationSnapshot(user, handle));
			requireAccess(access);
			if (!handle.equals(credential.userHandle()) || credential.version() != 0
					|| !credential.uvInitialized() || credential.lastUsedAt() != null
					|| credentials.findActive(access.accountId()).size() >= PasskeyCredential.MAX_PER_ACCOUNT
					|| credentials.isCredentialIdReserved(credential.credentialId())) {
				throw new PasskeyStorageException();
			}
			// Registration time is server-owned; library defaults are not lifecycle authority.
			credentials.insert(credential.toBuilder().createdAt(clock.instant()).build());
			return null;
		});
	}

	private RegistrationSnapshot registrationSnapshot(HttpUser user, PasskeyBytes handle) {
		List<PasskeyCredential> active = credentials.findActive(user.id());
		if (active.size() >= PasskeyCredential.MAX_PER_ACCOUNT) {
			throw new PasskeyStorageException();
		}
		return new RegistrationSnapshot(user, handle, active);
	}

	public record RegistrationSnapshot(HttpUser account, PasskeyBytes userHandle, List<PasskeyCredential> credentials) {
		public RegistrationSnapshot {
			credentials = List.copyOf(credentials);
		}
	}

	public void rename(PasskeyAccess access, PasskeyBytes credentialId, String label) {
		PasskeyCredential.validateLabel(label);
		transaction.execute(() -> {
			PasskeyCredential credential = requireOwn(access, credentialId);
			requireChanged(credentials.rename(credentialId, credential.version(), label));
			return null;
		});
	}

	public void revoke(PasskeyAccess access, PasskeyBytes credentialId) {
		transaction.execute(() -> {
			PasskeyCredential credential = requireOwn(access, credentialId);
			if (credentials.findActive(access.accountId()).size() == 1 && access.verifyingCredentialId() != null) {
				throw new PasskeyStorageException(); // Last key requires confirmed password fallback.
			}
			requireChanged(credentials.revoke(credentialId, credential.version(), clock.instant()));
			HttpUser user = requireActiveUser(access.accountId());
			users.save(new HttpUser(user.id(), user.username(), user.passwordHash(), user.enabled(), user.roles(),
					Math.incrementExact(user.sessionRevision())));
			return null;
		});
	}

	/**
	 * The future ceremony adapter performs library verification inside this callback,
	 * against freshly loaded material. State update and current account binding share
	 * the lifecycle lock. Never authenticate using a previously cached record.
	 */
	public HttpUser authenticate(PasskeyBytes credentialId, PasskeyBytes userHandle,
			Function<PasskeyCredential, VerifiedUsage> verify) {
		return transaction.execute(() -> {
			PasskeyCredential credential = credentials.findActiveById(credentialId)
					.orElseThrow(PasskeyStorageException::new);
			if (!credential.userHandle().equals(userHandle)) {
				throw new PasskeyStorageException();
			}
			long accountId = credentials.findAccountId(userHandle).orElseThrow(PasskeyStorageException::new);
			HttpUser user = requireActiveUser(accountId);
			VerifiedUsage usage = verify.apply(credential);
			if (usage == null || !usage.uvInitialized() || usage.signatureCount() < 0
					|| usage.signatureCount() > 0xffff_ffffL) {
				throw new PasskeyStorageException();
			}
			requireChanged(credentials.updateUsage(credentialId, credential.version(), usage.signatureCount(),
					usage.uvInitialized(), usage.backupState(), clock.instant()));
			return user;
		});
	}

	/** Already validated by the established library; no independent counter algorithm here. */
	public record VerifiedUsage(long signatureCount, boolean uvInitialized, boolean backupState) {
	}

	private PasskeyCredential requireOwn(PasskeyAccess access, PasskeyBytes credentialId) {
		requireAccess(access);
		PasskeyCredential credential = credentials.findActiveById(credentialId).orElseThrow(PasskeyStorageException::new);
		if (!credentials.findUserHandle(access.accountId()).filter(credential.userHandle()::equals).isPresent()) {
			throw new PasskeyStorageException();
		}
		return credential;
	}

	private HttpUser requireAccess(PasskeyAccess access) {
		if (access == null || access.verifiedAt() == null) {
			throw new PasskeyStorageException();
		}
		HttpUser user = requireActiveUser(access.accountId());
		Instant now = clock.instant();
		if (user.sessionRevision() != access.sessionRevision() || access.verifiedAt().isAfter(now)
				|| !access.verifiedAt().isAfter(now.minus(Duration.ofMinutes(5)))) {
			throw new PasskeyStorageException();
		}
		if (access.verifyingCredentialId() != null) {
			PasskeyCredential proof = credentials.findActiveById(access.verifyingCredentialId())
					.orElseThrow(PasskeyStorageException::new);
			if (!credentials.findUserHandle(user.id()).filter(proof.userHandle()::equals).isPresent()) {
				throw new PasskeyStorageException();
			}
		}
		return user;
	}

	private HttpUser requireActiveUser(long accountId) {
		HttpUser user = users.findById(accountId).orElseThrow(PasskeyStorageException::new);
		if (!user.enabled() || !(user.roles().contains(Role.USER) || user.roles().contains(Role.ADMIN))) {
			throw new PasskeyStorageException();
		}
		return user;
	}

	private static void requireChanged(boolean changed) {
		if (!changed) {
			throw new PasskeyStorageException();
		}
	}
}
