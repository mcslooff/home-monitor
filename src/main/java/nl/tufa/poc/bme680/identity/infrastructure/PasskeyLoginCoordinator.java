package nl.tufa.poc.bme680.identity.infrastructure;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.springframework.security.web.webauthn.api.PublicKeyCredentialRequestOptions;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyException;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Purpose;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;

@RequiredArgsConstructor
public final class PasskeyLoginCoordinator {
	private final PasskeyStorageService storage;
	private final PasskeyCeremonyStore<Object> ceremonies;
	private final PasskeyLoginLibrary library;
	private final PasskeyRegistrationJson json;
	private final String rpId;
	private final String origin;
	private final Supplier<PasskeyFeatures> features;

	public Start begin(PasskeyBytes sessionKey) {
		var configuration = features.get();
		if (!configuration.loginEnabled()) {
			throw invalid();
		}
		var binding = new Binding(sessionKey, Purpose.AUTHENTICATION, null, 0, null, rpId, origin);
		var options = library.options();
		String serialized = json.options(options);
		ceremonies.issue(binding, options, null, configuration.revision());
		return new Start(binding, serialized);
	}

	public HttpUser finish(Binding binding, String body, BooleanSupplier sessionCurrent) {
		var pending = ceremonies.consume(binding);
		if (binding.purpose() != Purpose.AUTHENTICATION || !rpId.equals(binding.rpId())
				|| !origin.equals(binding.origin()) || !sessionCurrent.getAsBoolean()
				|| !(pending.options() instanceof PublicKeyCredentialRequestOptions options)) {
			throw invalid();
		}
		var response = json.assertion(body);
		return storage.authenticate(new PasskeyBytes(response.getRawId().getBytes()),
				new PasskeyBytes(response.getResponse().getUserHandle().getBytes()), current -> {
					var configuration = features.get();
					if (!configuration.loginEnabled() || configuration.revision() != pending.configurationRevision()) {
						throw invalid();
					}
					if (!sessionCurrent.getAsBoolean()) {
						throw invalid();
					}
					var verified = library.verify(current, options, response);
					if (!sessionCurrent.getAsBoolean()) {
						throw invalid();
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

	public record Start(Binding binding, String optionsJson) {
		@Override
		public String toString() {
			return "[passkey login options]";
		}
	}
}
