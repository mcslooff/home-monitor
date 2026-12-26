package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.security.SecureRandom;
import org.springframework.web.util.WebUtils;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationCoordinator;

/** Only this small server-side session attribute contains the reauthentication proof. */
final class PasskeyBrowserState implements HttpSessionBindingListener {
	private static final String ATTRIBUTE = PasskeyBrowserState.class.getName();
	private static final SecureRandom RANDOM = new SecureRandom();
	private final PasskeyRegistrationCoordinator registration;
	private final PasskeyBytes sessionKey;
	private volatile PasskeyAccess access;
	private volatile Binding binding;
	private volatile boolean bound = true;

	private PasskeyBrowserState(PasskeyRegistrationCoordinator registration) {
		this.registration = registration;
		byte[] key = new byte[32];
		RANDOM.nextBytes(key);
		this.sessionKey = new PasskeyBytes(key);
	}

	static PasskeyBrowserState get(HttpSession session, PasskeyRegistrationCoordinator registration) {
		synchronized (WebUtils.getSessionMutex(session)) {
			if (session.getAttribute(ATTRIBUTE) instanceof PasskeyBrowserState state) {
				return state;
			}
			var state = new PasskeyBrowserState(registration);
			session.setAttribute(ATTRIBUTE, state);
			return state;
		}
	}

	static void cancelIfPresent(HttpSession session) {
		if (session != null && session.getAttribute(ATTRIBUTE) instanceof PasskeyBrowserState state) {
			state.cancel();
		}
	}

	static void forgetIfPresent(HttpSession session) {
		if (session != null && session.getAttribute(ATTRIBUTE) instanceof PasskeyBrowserState state) {
			state.forgetProof();
		}
	}

	PasskeyBytes sessionKey() {
		return sessionKey;
	}

	PasskeyAccess access() {
		return access;
	}

	void confirm(PasskeyAccess proof) {
		if (!bound) {
			throw new PasskeyStorageException();
		}
		cancel();
		access = proof;
	}

	void forgetProof() {
		cancel();
		access = null;
	}

	void started(Binding pending) {
		if (!bound) {
			cancel();
			throw new PasskeyStorageException();
		}
		binding = pending;
	}

	Binding binding() {
		return binding;
	}

	boolean current(PasskeyAccess proof, Binding pending) {
		return bound && access == proof && binding == pending;
	}

	void cancel() {
		registration.clearSession(sessionKey);
		binding = null;
	}

	@Override
	public void valueUnbound(HttpSessionBindingEvent event) {
		bound = false;
		forgetProof();
	}
}
