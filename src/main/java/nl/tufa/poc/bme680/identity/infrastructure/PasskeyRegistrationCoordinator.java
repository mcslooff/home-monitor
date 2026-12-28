package nl.tufa.poc.bme680.identity.infrastructure;

import java.util.function.Supplier;

import org.springframework.security.web.webauthn.api.PublicKeyCredentialCreationOptions;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyException;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Purpose;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;

/** Internal coordinator. Session keys, access evidence and binding are server-owned, never request DTOs. */
@RequiredArgsConstructor
public final class PasskeyRegistrationCoordinator {
	private final PasskeyStorageService storage;
	private final PasskeyCeremonyStore<Object> ceremonies;
	private final PasskeyRegistrationLibrary library;
	private final PasskeyRegistrationJson json;
	private final String rpId;
	private final String origin;
	private final Supplier<PasskeyFeatures> features;

	public Start begin(PasskeyAccess access, PasskeyBytes sessionKey, String label) {
		PasskeyCredential.validateLabel(label);
		var prepared = storage.prepareRegistration(access, snapshot -> {
			var configuration = features.get();
			if (!configuration.registrationEnabled()) {
				throw invalid();
			}
			return new Prepared(library.options(snapshot.account(), snapshot.userHandle(), snapshot.credentials()),
					configuration.revision());
		});
		var options = prepared.options();
		var binding = new Binding(sessionKey, Purpose.REGISTRATION, access.accountId(), access.sessionRevision(),
				new PasskeyBytes(options.getUser().getId().getBytes()), rpId, origin);
		String serialized = json.options(options);
		ceremonies.issue(binding, options, label, prepared.revision());
		return new Start(binding, serialized);
	}

	public void finish(PasskeyAccess access, Binding expected, String body,
			java.util.function.BooleanSupplier sessionCurrent) {
		var pending = ceremonies.consume(expected);
		if (access == null || expected.purpose() != Purpose.REGISTRATION || !rpId.equals(expected.rpId())
				|| !origin.equals(expected.origin()) || expected.accountId() != access.accountId()
				|| expected.sessionRevision() != access.sessionRevision()
				|| !(pending.options() instanceof PublicKeyCredentialCreationOptions)) {
			throw new PasskeyCeremonyException(PasskeyCeremonyException.Reason.INVALID_OR_EXPIRED);
		}
		storage.registerVerified(access, snapshot -> {
			var configuration = features.get();
			if (!configuration.registrationEnabled() || configuration.revision() != pending.configurationRevision()) {
				throw invalid();
			}
			if (!sessionCurrent.getAsBoolean() || !snapshot.userHandle().equals(expected.userHandle())) {
				throw new PasskeyCeremonyException(PasskeyCeremonyException.Reason.INVALID_OR_EXPIRED);
			}
			var response = json.response(body);
			var verified = library.verify(snapshot.account(), snapshot.userHandle(), snapshot.credentials(),
					(PublicKeyCredentialCreationOptions) pending.options(), response, pending.label());
			if (!sessionCurrent.getAsBoolean()) {
				throw new PasskeyCeremonyException(PasskeyCeremonyException.Reason.INVALID_OR_EXPIRED);
			}
			return verified;
		});
	}

	public void clearSession(PasskeyBytes sessionKey) {
		ceremonies.clearSession(sessionKey);
	}

	private static PasskeyCeremonyException invalid() {
		return new PasskeyCeremonyException(PasskeyCeremonyException.Reason.INVALID_OR_EXPIRED);
	}

	private record Prepared(PublicKeyCredentialCreationOptions options, long revision) {
		@Override
		public String toString() {
			return "[prepared passkey options]";
		}
	}

	public record Start(Binding binding, String optionsJson) {
		@Override
		public String toString() {
			return "[passkey registration options]";
		}
	}
}
