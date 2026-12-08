package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.identity.application.MqttAdministrationService;
import nl.tufa.poc.bme680.identity.application.MqttBrokerUnavailableException;
import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.identity.infrastructure.web.MqttFormNonces;
import nl.tufa.poc.bme680.identity.infrastructure.web.MqttUiController;
import nl.tufa.poc.bme680.identity.infrastructure.web.MqttUiErrors;
import nl.tufa.poc.bme680.security.BrowserResponses;

class MqttUiControllerTest {
	@Test
	void testUncertainMutationConsumesNonceWithoutCachingCredentialOrRetrying() {
		var mqtt = mock(MqttAdministrationService.class);
		var nonces = new MqttFormNonces();
		var controller = new MqttUiController(mqtt, nonces);
		var session = new MockHttpSession();
		var request = new MockHttpServletRequest();
		request.setSession(session);
		var nonce = nonces.issue(session, "credentials:7");
		when(mqtt.rotate(7)).thenThrow(new MqttBrokerUnavailableException());
		assertThrows(MqttBrokerUnavailableException.class,
				() -> controller.rotate(7, nonce, true, new ExtendedModelMap(), request));
		assertThrows(MqttManagementException.class,
				() -> controller.rotate(7, nonce, true, new ExtendedModelMap(), request));
		verify(mqtt).rotate(7);
	}

	@Test
	void testUncertainAndUnknownFailuresHaveInvestigationResponseWithoutFailureDetails() throws Exception {
		var responses = mock(BrowserResponses.class);
		var errors = new MqttUiErrors(responses);
		errors.unavailable(new MockHttpServletRequest(), new MockHttpServletResponse());
		verify(responses).error(any(), any(), eq(503), contains("de wijziging kan al gecommit zijn"));
		var unknownResponses = mock(BrowserResponses.class);
		new MqttUiErrors(unknownResponses).unexpected(new MockHttpServletRequest(), new MockHttpServletResponse());
		verify(unknownResponses).error(any(), any(), eq(503), contains("Niet automatisch opnieuw proberen"));
	}
}
