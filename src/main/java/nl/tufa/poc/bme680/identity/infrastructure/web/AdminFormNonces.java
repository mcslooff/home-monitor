package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

import jakarta.servlet.http.HttpSession;

/** Bounded session metadata only, never credentials. Consume before attempting a mutation. */
@Component
public class AdminFormNonces {
	private static final String ATTRIBUTE = AdminFormNonces.class.getName();

	public String issue(HttpSession session, String binding) {
		var state = state(session);
		synchronized (state) {
			while (state.tokens.size() >= 32) {
				state.tokens.remove(state.tokens.keySet().iterator().next());
			}
			String token = UUID.randomUUID().toString();
			state.tokens.put(token, new Entry(binding, Instant.now().plusSeconds(600)));
			return token;
		}
	}

	public void consume(HttpSession session, String token, String binding) {
		var state = state(session);
		synchronized (state) {
			var entry = state.tokens.remove(token);
			if (entry == null || !entry.binding().equals(binding) || !entry.expiresAt().isAfter(Instant.now())) {
				throw new ExpiredFormException();
			}
		}
	}

	private State state(HttpSession session) {
		synchronized (WebUtils.getSessionMutex(session)) {
			var state = (State) session.getAttribute(ATTRIBUTE);
			if (state == null) {
				state = new State();
				session.setAttribute(ATTRIBUTE, state);
			}
			return state;
		}
	}

	public static final class ExpiredFormException extends RuntimeException {
		private static final long serialVersionUID = 1L;
	}

	private record Entry(String binding, Instant expiresAt) { }

	private static final class State {
		private final LinkedHashMap<String, Entry> tokens = new LinkedHashMap<>();
	}
}
