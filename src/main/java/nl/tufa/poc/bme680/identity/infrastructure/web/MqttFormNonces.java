package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;

import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpSession;
import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.identity.application.MqttManagementException.Reason;

/** Bounded session metadata only, never credentials. Consume BEFORE attempting a mutation. */
@Component
public class MqttFormNonces {
	private static final String ATTRIBUTE = MqttFormNonces.class.getName();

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
				throw new MqttManagementException(Reason.CONFLICT,
						"Dit formulier is verlopen of al gebruikt. Controleer het overzicht; herhaal de actie niet automatisch.");
			}
		}
	}

	private State state(HttpSession session) {
		synchronized (session) {
			var state = (State) session.getAttribute(ATTRIBUTE);
			if (state == null) {
				state = new State();
				session.setAttribute(ATTRIBUTE, state);
			}
			return state;
		}
	}

	private record Entry(String binding, Instant expiresAt) { }

	private static final class State {
		private final LinkedHashMap<String, Entry> tokens = new LinkedHashMap<>();
	}
}
