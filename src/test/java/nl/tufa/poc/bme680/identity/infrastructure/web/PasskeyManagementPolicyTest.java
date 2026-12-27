package nl.tufa.poc.bme680.identity.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.identity.application.CredentialRecoveryService;
import nl.tufa.poc.bme680.identity.application.PasskeyAccess;
import nl.tufa.poc.bme680.identity.application.PasskeyReauthenticationService;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageException;
import nl.tufa.poc.bme680.identity.application.PasskeyStorageService;
import nl.tufa.poc.bme680.identity.application.PasskeySummary;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.application.UserSummary;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationCoordinator;
import nl.tufa.poc.bme680.security.StoredUserDetails;

/** Boundary policy only, with no network or cryptographic bypass attempts. */
class PasskeyManagementPolicyTest {
	private final PasskeyStorageService storage = mock(PasskeyStorageService.class);
	private final PasskeyReauthenticationService reauthentication = mock(PasskeyReauthenticationService.class);
	private final PasskeyRegistrationCoordinator registration = mock(PasskeyRegistrationCoordinator.class);
	private final PasskeyRegistrationSettings settings =
			new PasskeyRegistrationSettings(false, PasskeyRegistrationSettings.CANONICAL_ORIGIN);
	private final AdminFormNonces nonces = new AdminFormNonces();
	private final StoredUserDetails actor = mock(StoredUserDetails.class);
	private final MockHttpSession session = new MockHttpSession();
	private final PasskeyAccess proof = new PasskeyAccess(7, 3, Instant.now(), null);
	private final PasskeyBytes id = new PasskeyBytes(new byte[]{1, 2});
	private final PasskeyManagementController controller =
			new PasskeyManagementController(storage, reauthentication, registration, settings, nonces);

	@BeforeEach
	void prepare() {
		when(actor.getAccountId()).thenReturn(7L);
		when(actor.getSessionRevision()).thenReturn(3L);
		PasskeyBrowserState.get(session, registration).confirm(proof);
		when(storage.list(proof)).thenReturn(List.of(new PasskeySummary(id, "Own fixture", Instant.now(), null)));
	}

	@Test
	void testOwnRenameNeedsExplicitConfirmationAndSingleUseBoundNonce() {
		String token = formNonce("label");
		var response = new MockHttpServletResponse();
		controller.change(id.base64Url(), "label", token, "New name", true, actor,
				request("POST", "/account/passkeys/" + id.base64Url() + "/label"), response);
		verify(storage).rename(proof, id, "New name");
		assertEquals(303, response.getStatus());
		assertEquals("/account/passkeys?result=renamed", response.getHeader("Location"));
		assertThrows(AdminFormNonces.ExpiredFormException.class,
				() -> controller.change(id.base64Url(), "label", token, "New name", true, actor,
						request("POST", "/account/passkeys/" + id.base64Url() + "/label"), new MockHttpServletResponse()));
		assertThrows(IllegalArgumentException.class,
				() -> controller.change(id.base64Url(), "label", formNonce("label"), "New name", false, actor,
						request("POST", "/account/passkeys/" + id.base64Url() + "/label"), new MockHttpServletResponse()));
	}

	@Test
	void testRevocationEndsCurrentSessionOnlyAfterStorageConfirmsProcessing() {
		var response = new MockHttpServletResponse();
		controller.change(id.base64Url(), "revoke", formNonce("revoke"), "", true, actor,
				request("POST", "/account/passkeys/" + id.base64Url() + "/revoke"), response);
		verify(storage).revoke(proof, id);
		assertTrue(session.isInvalid());
		assertEquals("/login?accountChanged", response.getHeader("Location"));
	}

	@Test
	void testStorageFailureDoesNotClaimSuccessOrEndCurrentSession() {
		doThrow(new IllegalStateException("Disposable storage failure")).when(storage).revoke(proof, id);
		var response = new MockHttpServletResponse();
		String token = formNonce("revoke");
		assertThrows(IllegalStateException.class, () -> controller.change(id.base64Url(), "revoke", token, "", true,
				actor, request("POST", "/account/passkeys/" + id.base64Url() + "/revoke"), response));
		assertNull(response.getHeader("Location"));
		assertFalse(session.isInvalid());
	}

	@Test
	void testEditOnlySelectsFromCurrentOwnCredentialSnapshot() {
		var otherId = new PasskeyBytes(new byte[]{3, 4});
		assertThrows(PasskeyStorageException.class, () -> controller.edit(otherId.base64Url(), "label", actor,
				new ExtendedModelMap(), request("GET", "/account/passkeys/" + otherId.base64Url() + "/label")));
		verify(storage, never()).rename(any(), any(), any());
	}

	@Test
	void testChangedRevisionClearsProofBeforeAnyMutationAndWrongOriginIsRejected() {
		String token = formNonce("label");
		PasskeyBrowserState.get(session, registration).confirm(new PasskeyAccess(7, 2, Instant.now(), null));
		assertThrows(PasskeyStorageException.class,
				() -> controller.change(id.base64Url(), "label", token, "Name", true, actor,
						request("POST", "/account/passkeys/" + id.base64Url() + "/label"), new MockHttpServletResponse()));
		assertNull(PasskeyBrowserState.get(session, registration).access());
		var insecure = request("POST", "/account/passkeys/confirm");
		insecure.setSecure(false);
		assertThrows(PasskeyStorageException.class,
				() -> controller.confirm(actor, "fixture-password", insecure, new MockHttpServletResponse()));
		var wrongOrigin = request("POST", "/account/passkeys/confirm");
		wrongOrigin.removeHeader("Origin");
		assertThrows(PasskeyStorageException.class,
				() -> controller.confirm(actor, "fixture-password", wrongOrigin, new MockHttpServletResponse()));
		verify(storage, never()).rename(any(), any(), any());
	}

	@Test
	void testPasswordConfirmationIsAvailableWithoutRegistrationFlagAndWithoutJavascript() {
		when(reauthentication.confirmPassword(7, 3, "fixture-password")).thenReturn(proof);
		var response = new MockHttpServletResponse();
		controller.confirm(actor, "fixture-password", request("POST", "/account/passkeys/confirm"), response);
		assertEquals(proof, PasskeyBrowserState.get(session, registration).access());
		assertEquals("/account/passkeys", response.getHeader("Location"));
	}

	@Test
	void testCredentialIdentifierHasCanonicalEncodingAndStorageBounds() {
		assertEquals(id, PasskeyManagementController.credentialId(id.base64Url()));
		for (String value : List.of("", "A", "AQ==", "AR", "a".repeat(1365))) {
			assertThrows(IllegalArgumentException.class, () -> PasskeyManagementController.credentialId(value));
		}
	}

	@Test
	void testAdministratorRecoveryBindsNonceAndSelectedAccountBeforeSuccess() {
		var recovery = mock(CredentialRecoveryService.class);
		var users = mock(UserAdministrationService.class);
		when(users.get(8)).thenReturn(new UserSummary(8, "selected", true, Set.of(Role.USER)));
		var recoveryController = new CredentialRecoveryController(recovery, users, nonces, settings);
		var model = new ExtendedModelMap();
		String path = "/admin/ui/users/8/credential-recovery";
		assertEquals("admin/users/credential-recovery", recoveryController.page(8, model, request("GET", path)));
		var response = new MockHttpServletResponse();
		recoveryController.recover(8, (String) model.get("nonce"), "selected", "admin-password",
				"replacement-password", "replacement-password", true, actor, request("POST", path), response);
		verify(recovery).recover(7, 3, "admin-password", 8, "selected", "replacement-password");
		assertEquals("/admin/ui/users/8?result=recovered", response.getHeader("Location"));
	}

	@Test
	void testRecoveryRequiresTargetBoundNonceAndMatchingExplicitPasswordConfirmation() {
		var recovery = mock(CredentialRecoveryService.class);
		var users = mock(UserAdministrationService.class);
		when(users.get(8)).thenReturn(new UserSummary(8, "selected", true, Set.of(Role.USER)));
		var recoveryController = new CredentialRecoveryController(recovery, users, nonces, settings);
		String path = "/admin/ui/users/8/credential-recovery";
		var model = new ExtendedModelMap();
		recoveryController.page(8, model, request("GET", path));
		String token = (String) model.get("nonce");
		assertThrows(AdminFormNonces.ExpiredFormException.class, () -> recoveryController.recover(
				9, token, "selected", "admin-password", "replacement-password", "replacement-password",
				true, actor, request("POST", "/admin/ui/users/9/credential-recovery"), new MockHttpServletResponse()));
		for (boolean confirmed : new boolean[]{true, false}) {
			recoveryController.page(8, model, request("GET", path));
			String fresh = (String) model.get("nonce");
			assertThrows(IllegalArgumentException.class, () -> recoveryController.recover(
					8, fresh, "selected", "admin-password", "replacement-password",
					confirmed ? "different-password" : "replacement-password", confirmed,
					actor, request("POST", path), new MockHttpServletResponse()));
		}
		verify(recovery, never()).recover(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
				any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());
	}

	@Test
	void testOwnAdministratorRecoveryEndsCurrentSessionAfterConfirmedProcessing() {
		var recovery = mock(CredentialRecoveryService.class);
		var users = mock(UserAdministrationService.class);
		when(users.get(7)).thenReturn(new UserSummary(7, "selected", true, Set.of(Role.ADMIN)));
		var recoveryController = new CredentialRecoveryController(recovery, users, nonces, settings);
		String path = "/admin/ui/users/7/credential-recovery";
		var model = new ExtendedModelMap();
		recoveryController.page(7, model, request("GET", path));
		var response = new MockHttpServletResponse();
		recoveryController.recover(7, (String) model.get("nonce"), "selected", "admin-password",
				"replacement-password", "replacement-password", true, actor, request("POST", path), response);
		verify(recovery).recover(7, 3, "admin-password", 7, "selected", "replacement-password");
		assertTrue(session.isInvalid());
		assertEquals("/login?accountChanged", response.getHeader("Location"));
	}

	private String formNonce(String operation) {
		var model = new ExtendedModelMap();
		assertEquals("browser/passkey-edit", controller.edit(id.base64Url(), operation, actor, model,
				request("GET", "/account/passkeys/" + id.base64Url() + "/" + operation)));
		return (String) model.get("nonce");
	}

	private MockHttpServletRequest request(String method, String path) {
		var request = new MockHttpServletRequest(method, path);
		request.setSession(session);
		request.setSecure(true);
		request.setServerName("pai01.home");
		request.setServerPort(8443);
		request.addHeader("Origin", settings.origin());
		return request;
	}
}
