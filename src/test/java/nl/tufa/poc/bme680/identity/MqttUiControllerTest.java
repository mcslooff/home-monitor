package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.identity.application.MqttAdministrationService;
import nl.tufa.poc.bme680.identity.application.MqttBrokerUnavailableException;
import nl.tufa.poc.bme680.identity.application.MqttIdentitySummary;
import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity.Kind;
import nl.tufa.poc.bme680.identity.infrastructure.web.MqttFormNonces;
import nl.tufa.poc.bme680.identity.infrastructure.web.MqttUiController;
import nl.tufa.poc.bme680.identity.infrastructure.web.MqttUiErrors;
import nl.tufa.poc.bme680.security.BrowserResponses;

class MqttUiControllerTest {
	@Test
	void testAccountFiltersCombineSearchTypeAndStatusWithoutMutatingAccounts() {
		var mqtt = mock(MqttAdministrationService.class);
		var device = new MqttIdentitySummary(1, "Sensor", true, Kind.DEVICE, "Woonkamer", List.of(), 1, List.of("Sensor:v1"));
		var service = new MqttIdentitySummary(2, "Backend", false, Kind.SERVICE, null, List.of(), 1, List.of("Backend:v1"));
		when(mqtt.list()).thenReturn(List.of(device, service));
		var controller = new MqttUiController(mqtt, new MqttFormNonces());
		var model = new ExtendedModelMap();
		controller.list(" WOON ", "DEVICE", "enabled", "", model, new MockHttpServletRequest());
		assertEquals(List.of(device), model.get("identities"));
		controller.list("", "SERVICE", "disabled", "", model, new MockHttpServletRequest());
		assertEquals(List.of(service), model.get("identities"));
		controller.list("unknown", "", "", "", model, new MockHttpServletRequest());
		assertEquals(List.of(), model.get("identities"));
	}

	@Test
	void testConfirmedStatusChangeReturnsToTheSameOverviewForOrdinaryAndHtmxForms() {
		var mqtt = mock(MqttAdministrationService.class);
		var nonces = new MqttFormNonces();
		var controller = new MqttUiController(mqtt, nonces);
		for (boolean htmx : List.of(true, false)) {
			var request = new MockHttpServletRequest("POST", "/monitor/admin/ui/mqtt-identities/7/enabled");
			request.setContextPath("/monitor");
			request.setServletPath("/admin/ui/mqtt-identities/7/enabled");
			request.addHeader("HX-Request", Boolean.toString(htmx));
			request.addParameter("overview", "q=room&kind=DEVICE&status=enabled");
			var nonce = nonces.issue(request.getSession(), "enabled:7");
			var response = controller.enabled(7, nonce, false, true, request);
			assertEquals("/monitor/admin/ui/mqtt-identities?q=room&kind=DEVICE&status=enabled&result=enabled",
					response.getHeaders().getFirst(htmx ? "HX-Redirect" : "Location"));
			assertThrows(MqttManagementException.class, () -> nonces.consume(request.getSession(), nonce, "enabled:7"));
		}
		verify(mqtt, org.mockito.Mockito.times(2)).setEnabled(7, false);
	}

	@Test
	void testInvalidAccountFieldsPreserveInputWithoutProvisioningOrIssuingNonce() {
		var mqtt = mock(MqttAdministrationService.class);
		var nonces = mock(MqttFormNonces.class);
		var controller = new MqttUiController(mqtt, nonces);
		var model = new ExtendedModelMap();
		assertEquals("admin/mqtt/new", controller.prepareDevice("sensor", "", model, new MockHttpServletRequest()));
		assertEquals("sensor", model.get("username"));
		assertEquals("", model.get("deviceId"));
		assertTrue(((Map<?, ?>) model.get("errors")).containsKey("deviceId"));
		assertEquals("admin/mqtt/new", controller.prepareService("", model, new MockHttpServletRequest()));
		assertTrue(((Map<?, ?>) model.get("errors")).containsKey("username"));
		verifyNoInteractions(mqtt, nonces);
	}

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
