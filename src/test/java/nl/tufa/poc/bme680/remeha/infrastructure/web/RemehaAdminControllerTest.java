package nl.tufa.poc.bme680.remeha.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.anyBoolean;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.identity.infrastructure.web.AdminFormNonces;
import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore.Outcome;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;

class RemehaAdminControllerTest {
	private final RemehaAuthentication authentication = mock(RemehaAuthentication.class);
	private final RemehaCollector collector = mock(RemehaCollector.class);
	private final RemehaCollectionSettingsStore settings = mock(RemehaCollectionSettingsStore.class);
	private final RemehaAdminController controller = new RemehaAdminController(authentication, collector, new AdminFormNonces(), settings,
			Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneOffset.UTC));
	private final MockHttpSession session = new MockHttpSession();

	@BeforeEach
	void setup() {
		when(settings.current()).thenReturn(RemehaCollectionSettings.defaults());
		when(authentication.status()).thenReturn(new RemehaAuthentication.Status(7, true, false, false,
				Instant.EPOCH, Instant.parse("2026-12-28T12:00:00Z"), null, false));
		when(collector.status()).thenReturn(new RemehaCollectionStore.Status("fixture-source", Outcome.DISABLED,
				null, null, Instant.EPOCH, null, 0));
	}

	@Test
	void testPageUsesSafeStatusAndSeparateRevisionBoundNonces() {
		var model = page();
		assertEquals(authentication.status(), model.get("remeha"));
		assertEquals("28-12-2026 13:00:00 +01:00", model.get("validatedAt"));
		assertNotEquals(model.get("validationNonce"), model.get("enableNonce"));
		assertNotEquals(model.get("enableNonce"), model.get("disableNonce"));
		var response = new MockHttpServletResponse();
		controller.enable((String) model.get("validationNonce"), "7", request("POST"), response);
		assertEquals("/admin/ui/remeha?result=STALE", response.getHeader("Location"));
		verify(authentication, never()).setEnabled(anyLong(), anyBoolean());
	}

	@Test
	void testCollectionFailureIsSeparateFromCredentialValidationAndOldSuccessTime() {
		when(collector.status()).thenReturn(new RemehaCollectionStore.Status("fixture-source", Outcome.STORAGE,
				Instant.parse("2026-12-28T13:00:00Z"), Instant.parse("2026-12-28T12:59:00Z"),
				Instant.parse("2026-12-28T13:01:00Z"), null, 1));
		var model = page();
		assertEquals("28-12-2026 13:59:00 +01:00", model.get("collectionSucceededAt"));
		assertTrue(model.get("collectionOutcome").toString().contains("geen nieuwe versheidsclaim"));
		assertEquals(false, model.get("collectorAvailable"));
		assertFalse(model.toString().contains("fixture-source"));
		assertEquals(true, model.get("collectionWarning"));
	}

	@Test
	void testAvailableCollectorAndConsentDoNotClaimHealthOrStartAuthenticationOnGet() {
		when(authentication.status()).thenReturn(new RemehaAuthentication.Status(7, true, true, false,
				Instant.EPOCH, Instant.parse("2026-12-28T12:00:00Z"), null, false));
		when(collector.available()).thenReturn(true);
		var model = page();
		var view = (RemehaAdminView) model.get("adminView");
		assertEquals("Uitlezen ingeschakeld", view.title());
		assertFalse(view.credentialsOpen());
		assertEquals(true, model.get("collectorAvailable"));
		verify(authentication, never()).validateAndSave(anyLong(), anyString(), anyString());
		verify(authentication, never()).setEnabled(anyLong(), anyBoolean());
	}

	@Test
	void testValidationConsumesNonceBeforeCallAndRemembersOnlyAccountWithoutEnabling() {
		var model = page();
		var response = new MockHttpServletResponse();
		String nonce = (String) model.get("validationNonce");
		controller.validate(nonce, "7", "external-fixture@example.invalid", "remote-fixture-password",
				request("POST"), response);
		assertEquals(303, response.getStatus());
		assertEquals("/admin/ui/remeha?result=validate", response.getHeader("Location"));
		assertEquals("no-store", response.getHeader("Cache-Control"));
		verify(authentication).validateAndSave(7, "external-fixture@example.invalid", "remote-fixture-password");
		verify(authentication, never()).setEnabled(anyLong(), anyBoolean());
		controller.validate(nonce, "7", "not-accepted@example.invalid", "remote-fixture-password",
				request("POST"), response);
		assertEquals("/admin/ui/remeha?result=STALE", response.getHeader("Location"));
		verify(authentication, times(1)).validateAndSave(anyLong(), anyString(), anyString());
		assertFalse(model.toString().contains("remote-fixture-password"));
		assertFalse(model.toString().contains("external-fixture@example.invalid"));
		assertEquals("external-fixture@example.invalid", page().get("account"));
		for (String name : java.util.Collections.list(session.getAttributeNames())) {
			assertFalse(String.valueOf(session.getAttribute(name)).contains("remote-fixture-password"));
		}
		assertFalse(java.util.Collections.list(session.getAttributeNames()).stream()
				.anyMatch(name -> name.contains("Flash") || name.contains("SavedRequest")));
	}

	@Test
	void testFailedValidationRedirectsOnlyAnEnumAndRetainsAccountButNeverPassword() {
		when(authentication.validateAndSave(7, "fixture-account", "fixture-password"))
				.thenThrow(new RemehaAuthFailure(Reason.AUTHENTICATION));
		var response = new MockHttpServletResponse();
		controller.validate((String) page().get("validationNonce"), "7", "fixture-account", "fixture-password",
				request("POST"), response);
		assertEquals("/admin/ui/remeha?result=AUTHENTICATION", response.getHeader("Location"));
		var model = new ExtendedModelMap();
		controller.page("AUTHENTICATION", model, request("GET"), response);
		assertTrue(model.get("feedback").toString().contains("afgewezen"));
		assertFalse(model.toString().contains("fixture-password"));
		assertEquals("fixture-account", model.get("account"));
		assertEquals("fixture-account", page().get("account"));
		var other = request("GET");
		other.setSession(new MockHttpSession());
		var otherModel = new ExtendedModelMap();
		controller.page("", otherModel, other, new MockHttpServletResponse());
		assertEquals("", otherModel.get("account"));
	}

	@Test
	void testExplicitEnableAndDisableUseIndependentNoncesWithoutValidation() {
		var model = page();
		var response = new MockHttpServletResponse();
		controller.enable((String) model.get("enableNonce"), "7", request("POST"), response);
		assertEquals("/admin/ui/remeha?result=enable", response.getHeader("Location"));
		verify(authentication).setEnabled(7, true);
		controller.disable((String) model.get("disableNonce"), "7", request("POST"), response);
		assertEquals("/admin/ui/remeha?result=disable", response.getHeader("Location"));
		verify(authentication).setEnabled(7, false);
		verify(authentication, never()).validateAndSave(anyLong(), anyString(), anyString());
		assertEquals("", page().get("account"));
	}

	@Test
	void testUnknownFeedbackMalformedRevisionAndQueryParametersNeverEchoOrTriggerValidation() {
		var model = new ExtendedModelMap();
		controller.page("untrusted-fixture-secret", model, request("GET"), new MockHttpServletResponse());
		assertEquals("", model.get("feedback"));
		var response = new MockHttpServletResponse();
		controller.validate((String) model.get("validationNonce"), "untrusted-fixture-secret",
				"fixture", "fixture", request("POST"), response);
		assertEquals("/admin/ui/remeha?result=INPUT", response.getHeader("Location"));
		var query = request("POST");
		query.setQueryString("account=must-not-be-used");
		controller.validate((String) model.get("validationNonce"), "7", "fixture", "fixture", query, response);
		assertEquals("/admin/ui/remeha?result=INPUT", response.getHeader("Location"));
		verify(authentication, never()).validateAndSave(anyLong(), anyString(), anyString());
		assertEquals("", page().get("account"));
	}

	@Test
	void testHtmxSubmissionRequestsFullNavigationWithoutSerializingAnyModel() throws Exception {
		var request = request("POST");
		request.setContextPath("/monitor");
		request.addHeader("HX-Request", "true");
		var response = new MockHttpServletResponse();
		controller.disable((String) page().get("disableNonce"), "7", request, response);
		assertEquals(200, response.getStatus());
		assertEquals("/monitor/admin/ui/remeha?result=disable", response.getHeader("HX-Redirect"));
		assertEquals("", response.getContentAsString());
	}

	private ExtendedModelMap page() {
		var model = new ExtendedModelMap();
		assertEquals("admin/remeha", controller.page("", model, request("GET"), new MockHttpServletResponse()));
		return model;
	}

	private MockHttpServletRequest request(String method) {
		var request = new MockHttpServletRequest(method, "/admin/ui/remeha");
		request.setSession(session);
		return request;
	}
}
