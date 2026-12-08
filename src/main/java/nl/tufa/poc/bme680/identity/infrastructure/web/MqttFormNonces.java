package nl.tufa.poc.bme680.identity.infrastructure.web;

import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpSession;
import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.identity.application.MqttManagementException.Reason;

/** Bounded session metadata only, never credentials. Consume BEFORE attempting a mutation. */
@Component
public class MqttFormNonces {
	private final AdminFormNonces nonces = new AdminFormNonces();

	public String issue(HttpSession session, String binding) {
		return nonces.issue(session, binding);
	}

	public void consume(HttpSession session, String token, String binding) {
		try {
			nonces.consume(session, token, binding);
		} catch (AdminFormNonces.ExpiredFormException failure) {
			throw new MqttManagementException(Reason.CONFLICT,
					"Dit formulier is verlopen of al gebruikt. Controleer het overzicht; herhaal de actie niet automatisch.");
		}
	}
}
