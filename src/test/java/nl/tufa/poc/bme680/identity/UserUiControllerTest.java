package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.identity.application.UserSummary;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.infrastructure.web.AdminFormNonces;
import nl.tufa.poc.bme680.identity.infrastructure.web.UserUiController;
import nl.tufa.poc.bme680.identity.infrastructure.web.UserUiErrors;
import nl.tufa.poc.bme680.security.BrowserResponses;
import nl.tufa.poc.bme680.security.StoredUserDetails;
import nl.tufa.poc.bme680.security.WebSecurity;

class UserUiControllerTest {
	private final UserAdministrationService users = mock(UserAdministrationService.class);
	private final AdminFormNonces nonces = new AdminFormNonces();
	private final UserUiController controller = new UserUiController(users, nonces);

	@Test
	void testFiltersShowCombinedRolesWithoutExclusiveClientClassification() {
		var combined = new UserSummary(1, "RoomClient", true, Set.of(Role.USER, Role.SENSOR));
		var admin = new UserSummary(2, "operator", false, Set.of(Role.ADMIN));
		when(users.list()).thenReturn(List.of(combined, admin));
		var model = new ExtendedModelMap();
		controller.list(" ROOM ", "SENSOR", "enabled", "", model, new MockHttpServletRequest());
		assertEquals(List.of(combined), model.get("accounts"));
		controller.list("", "USER", "", "", model, new MockHttpServletRequest());
		assertEquals(List.of(combined), model.get("accounts"));
		controller.list("", "ADMIN", "disabled", "", model, new MockHttpServletRequest());
		assertEquals(List.of(admin), model.get("accounts"));
	}

	@Test
	void testInvalidPasswordKeepsOnlySafeFieldsAndIssuesFreshForm() {
		var request = new MockHttpServletRequest();
		request.setSession(new MockHttpSession());
		request.addHeader("HX-Request", "true");
		var first = nonces.issue(request.getSession(), "http-users:create");
		var model = new ExtendedModelMap();
		var response = new MockHttpServletResponse();
		String password = "é".repeat(40);
		assertEquals("admin/users/new :: content", controller.create("sensor", password, password, "false",
				List.of("USER", "SENSOR"), first, true, model, request, response));
		assertEquals(400, response.getStatus());
		assertEquals("sensor", model.get("username"));
		assertEquals(false, model.get("enabled"));
		assertEquals(Set.of(Role.USER, Role.SENSOR), model.get("selectedRoles"));
		assertTrue(((Map<?, ?>) model.get("errors")).containsKey("password"));
		assertFalse(model.toString().contains(password));
		assertFalse(model.containsKey("password"));
		assertThrows(AdminFormNonces.ExpiredFormException.class,
				() -> nonces.consume(request.getSession(), first, "http-users:create"));
		nonces.consume(request.getSession(), (String) model.get("nonce"), "http-users:create");
		verifyNoInteractions(users);
	}

	@Test
	void testAdapterUsesTrustedActorAndBackendStillDecidesPolicy() {
		var actor = actor();
		when(users.get(99)).thenReturn(new UserSummary(99, "target", true, Set.of(Role.SENSOR)));
		var request = new MockHttpServletRequest();
		request.addParameter("actorId", "99");
		var nonce = nonces.issue(request.getSession(), "http-users:roles:99");
		var response = new MockHttpServletResponse();
		controller.changeRoles(99, List.of("USER", "SENSOR"), nonce, true, actor,
				new ExtendedModelMap(), request, response);
		verify(users).changeRoles(actor.getAccountId(), 99, Set.of(Role.USER, Role.SENSOR));
		assertEquals(303, response.getStatus());
		assertEquals("/admin/ui/users/99?result=roles", response.getHeader("Location"));
	}

	@Test
	void testConfirmedChangeReturnsToTheSameFiltersWithoutChangingNonceOrActorPolicy() {
		var actor = actor();
		when(users.get(99)).thenReturn(new UserSummary(99, "target", true, Set.of(Role.SENSOR)));
		for (boolean htmx : List.of(true, false)) {
			var request = new MockHttpServletRequest("POST", "/monitor/admin/ui/users/99/roles");
			request.setContextPath("/monitor");
			request.setServletPath("/admin/ui/users/99/roles");
			request.addHeader("HX-Request", Boolean.toString(htmx));
			request.addParameter("overview", "q=target&role=SENSOR&status=enabled");
			var nonce = nonces.issue(request.getSession(), "http-users:roles:99");
			var response = new MockHttpServletResponse();
			controller.changeRoles(99, List.of("USER"), nonce, true, actor, new ExtendedModelMap(), request, response);
			assertEquals("/monitor/admin/ui/users?q=target&role=SENSOR&status=enabled&result=roles",
					response.getHeader(htmx ? "HX-Redirect" : "Location"));
			assertThrows(AdminFormNonces.ExpiredFormException.class,
					() -> nonces.consume(request.getSession(), nonce, "http-users:roles:99"));
		}
		verify(users, org.mockito.Mockito.times(2)).changeRoles(actor.getAccountId(), 99, Set.of(Role.USER));
	}

	@Test
	void testOwnChangeLogsOutAndKeepsOnlyTheReadOnlyFilteredOverviewAsLoginDestination() {
		var actor = actor();
		when(users.get(7)).thenReturn(new UserSummary(7, "operator", true, Set.of(Role.ADMIN)));
		var request = new MockHttpServletRequest("POST", "/admin/ui/users/7/roles");
		request.setServletPath("/admin/ui/users/7/roles");
		request.addParameter("overview", "q=operator&role=ADMIN&status=enabled");
		var session = new MockHttpSession();
		request.setSession(session);
		var nonce = nonces.issue(session, "http-users:roles:7");
		var response = new MockHttpServletResponse();
		controller.changeRoles(7, List.of("ADMIN", "USER"), nonce, true, actor, new ExtendedModelMap(), request, response);
		assertTrue(session.isInvalid());
		assertEquals("/login?accountChanged&next=%2Fadmin%2Fui%2Fusers%3Fq%3Doperator%26role%3DADMIN%26status%3Denabled",
				response.getHeader("Location"));
		verify(users).changeRoles(7, 7, Set.of(Role.ADMIN, Role.USER));
	}

	@Test
	void testUncertainPasswordMutationCannotBeReplayedAndDoesNotSavePassword() {
		var actor = actor();
		when(users.get(99)).thenReturn(new UserSummary(99, "target", true, Set.of(Role.SENSOR)));
		String password = "test-new-http-password";
		doThrow(new TransactionSystemException("private storage details")).when(users).resetPassword(99, password);
		var request = new MockHttpServletRequest();
		var nonce = nonces.issue(request.getSession(), "http-users:password:99");
		var model = new ExtendedModelMap();
		assertThrows(TransactionSystemException.class, () -> controller.resetPassword(99, password, password,
				nonce, true, actor, model, request, new MockHttpServletResponse()));
		assertThrows(AdminFormNonces.ExpiredFormException.class, () -> controller.resetPassword(99, password, password,
				nonce, true, actor, model, request, new MockHttpServletResponse()));
		assertFalse(model.toString().contains(password));
		assertEquals(List.of(AdminFormNonces.class.getName()),
				java.util.Collections.list(request.getSession().getAttributeNames()));
		verify(users).resetPassword(99, password);
	}

	@Test
	void testSafeErrorMessagesExplainLastAdministratorAndUncertainOutcomes() throws Exception {
		var responses = mock(BrowserResponses.class);
		var errors = new UserUiErrors(responses);
		var request = new MockHttpServletRequest();
		var response = new MockHttpServletResponse();
		errors.policy(new UserManagementException(UserManagementException.Reason.CONFLICT,
				"Cannot delete, lock or demote the last enabled administrator"), request, response);
		verify(responses).error(eq(request), eq(response), eq(409), contains("minstens één ingeschakelde beheerder"));
		errors.unavailable(request, response);
		verify(responses).error(eq(request), eq(response), eq(503), contains("kan al opgeslagen zijn"));
		errors.policy(new UserManagementException(UserManagementException.Reason.INVALID_REQUEST,
				"test-private-password"), request, response);
		verify(responses).error(eq(request), eq(response), eq(400), eq("De accountgegevens zijn ongeldig. Open het overzicht om de actuele toestand te bekijken."));
	}

	private StoredUserDetails actor() {
		return new StoredUserDetails(new HttpUser(7L, "operator",
				new PasswordHash(new WebSecurity().passwordEncoder().encode("test-original-secret")), true, Set.of(Role.ADMIN)));
	}
}
