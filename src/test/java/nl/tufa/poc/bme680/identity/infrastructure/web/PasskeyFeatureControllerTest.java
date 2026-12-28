package nl.tufa.poc.bme680.identity.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.anyBoolean;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.identity.application.PasskeyFeatureService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyFeatures;
import nl.tufa.poc.bme680.security.StoredUserDetails;

/** In-process form policy; no network or cryptographic protocol probes. */
class PasskeyFeatureControllerTest {
	private final PasskeyFeatureService features = mock(PasskeyFeatureService.class);
	private final AdminFormNonces nonces = new AdminFormNonces();
	private final PasskeyFeatureController controller = new PasskeyFeatureController(features,
			new PasskeyRegistrationSettings(false, PasskeyRegistrationSettings.CANONICAL_ORIGIN), nonces);
	private final StoredUserDetails actor = mock(StoredUserDetails.class);
	private final MockHttpSession session = new MockHttpSession();

	@BeforeEach
	void prepare() {
		when(actor.getAccountId()).thenReturn(7L);
		when(actor.getSessionRevision()).thenReturn(3L);
		when(features.current()).thenReturn(new PasskeyFeatures(false, false, 4));
	}

	@Test
	void testPageUsesDurableStateAndChangesOnlyWithSingleUseBoundNonce() {
		var model = new ExtendedModelMap();
		assertEquals("admin/passkeys", controller.page(model, request("GET")));
		assertEquals(features.current(), model.get("features"));
		String token = (String) model.get("nonce");
		var response = new MockHttpServletResponse();
		assertNull(controller.change(token, 4, true, false, "own-password", actor,
				model, request("POST"), response));
		verify(features).change(7, 3, "own-password", 4, true, false);
		assertEquals(303, response.getStatus());
		assertEquals("/admin/ui/passkeys?saved", response.getHeader("Location"));
		assertThrows(AdminFormNonces.ExpiredFormException.class, () -> controller.change(token, 4, true, false,
				"own-password", actor, model, request("POST"), new MockHttpServletResponse()));
		assertFalse(model.containsValue("own-password"));
	}

	@Test
	void testWrongOriginOrUntrustedTransportCannotChangeSettings() {
		var insecure = request("POST");
		insecure.setSecure(false);
		assertThrows(PasskeyStorageException.class, () -> controller.change(token(), 4, true, true,
				"own-password", actor, new ExtendedModelMap(), insecure, new MockHttpServletResponse()));
		var origin = request("POST");
		origin.removeHeader("Origin");
		assertThrows(PasskeyStorageException.class, () -> controller.change(token(), 4, true, true,
				"own-password", actor, new ExtendedModelMap(), origin, new MockHttpServletResponse()));
		verify(features, never()).change(anyLong(), anyLong(), anyString(), anyLong(), anyBoolean(), anyBoolean());
	}

	@Test
	void testInvalidPasswordAndConflictRedisplayFreshStateAndNonceWithoutPassword() {
		for (var failure : new RuntimeException[]{new PasskeyStorageException(),
				new UserManagementException(UserManagementException.Reason.CONFLICT, "Passkey settings changed")}) {
			doThrow(failure).when(features).change(7, 3, "own-password", 4, true, true);
			var model = new ExtendedModelMap();
			var response = new MockHttpServletResponse();
			assertEquals("admin/passkeys", controller.change(token(), 4, true, true, "own-password", actor,
					model, request("POST"), response));
			assertEquals(failure instanceof PasskeyStorageException ? 400 : 409, response.getStatus());
			assertEquals(features.current(), model.get("features"));
			assertFalse(model.containsValue("own-password"));
			assertNull(response.getHeader("Location"));
		}
	}

	private String token() {
		var model = new ExtendedModelMap();
		controller.page(model, request("GET"));
		return (String) model.get("nonce");
	}

	private MockHttpServletRequest request(String method) {
		var request = new MockHttpServletRequest(method, "/admin/ui/passkeys");
		request.setSession(session);
		request.setSecure(true);
		request.setServerName("pai01.home");
		request.setServerPort(8443);
		request.addHeader("Origin", PasskeyRegistrationSettings.CANONICAL_ORIGIN);
		return request;
	}
}
