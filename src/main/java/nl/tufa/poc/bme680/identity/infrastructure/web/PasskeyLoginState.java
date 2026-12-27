package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.security.SecureRandom;
import org.springframework.web.util.WebUtils;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import nl.tufa.poc.bme680.identity.application.PasskeyCeremonyStore.Binding;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;

/** Anonymous-session state, deliberately separate from own-account reauthentication proof. */
final class PasskeyLoginState implements HttpSessionBindingListener {
	private static final String ATTRIBUTE = PasskeyLoginState.class.getName();
	private static final SecureRandom RANDOM = new SecureRandom();
	private final PasskeyLoginCoordinator login;
	private final PasskeyBytes sessionKey;
	private volatile Binding binding;
	private volatile String target = "";
	private volatile boolean bound = true;

	private PasskeyLoginState(PasskeyLoginCoordinator login) {
		this.login = login;
		byte[] key = new byte[32];
		RANDOM.nextBytes(key);
		sessionKey = new PasskeyBytes(key);
	}

	static PasskeyLoginState get(HttpSession session, PasskeyLoginCoordinator login) {
		synchronized (WebUtils.getSessionMutex(session)) {
			if (session.getAttribute(ATTRIBUTE) instanceof PasskeyLoginState state) {
				return state;
			}
			var state = new PasskeyLoginState(login);
			session.setAttribute(ATTRIBUTE, state);
			return state;
		}
	}

	static void cancelIfPresent(HttpSession session) {
		if (session != null && session.getAttribute(ATTRIBUTE) instanceof PasskeyLoginState state) {
			state.cancel();
		}
	}

	synchronized String begin(String destination) {
		cancel();
		if (!bound) {
			throw new IllegalStateException("Login session has ended");
		}
		var start = login.begin(sessionKey);
		binding = start.binding();
		target = destination;
		return start.optionsJson();
	}

	Binding binding() {
		return binding;
	}

	String target() {
		return target;
	}

	boolean current(Binding expected) {
		return bound && expected != null && binding == expected;
	}

	synchronized void cancel() {
		binding = null;
		target = "";
		login.clearSession(sessionKey);
	}

	@Override
	public synchronized void valueUnbound(HttpSessionBindingEvent event) {
		bound = false;
		cancel();
	}
}
