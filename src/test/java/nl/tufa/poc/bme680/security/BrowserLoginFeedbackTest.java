package nl.tufa.poc.bme680.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.thymeleaf.TemplateEngine;

class BrowserLoginFeedbackTest {
	@Test
	void testUsernameHintIsBoundedOneUseAndOnlyShownAfterFailure() {
		var request = new MockHttpServletRequest("POST", "/login");
		request.setParameter("username", " reader ");
		request.setParameter("password", "never-retained");
		BrowserLoginFeedback.rememberUsername(request);
		request.setParameter("error", "");
		assertEquals("reader", BrowserLoginFeedback.takeUsername(request));
		assertEquals("", BrowserLoginFeedback.takeUsername(request));
		for (String value : List.of("x".repeat(65), "name\nother", "\t", "")) {
			request.setParameter("username", value);
			BrowserLoginFeedback.rememberUsername(request);
			assertEquals("", BrowserLoginFeedback.takeUsername(request));
		}
		request.setParameter("username", "reader");
		BrowserLoginFeedback.rememberUsername(request);
		request.removeParameter("error");
		assertEquals("", BrowserLoginFeedback.takeUsername(request));
		request.setParameter("error", "");
		assertEquals("", BrowserLoginFeedback.takeUsername(request));
	}

	@Test
	void testClearAndMissingHintDoNotCreateASession() {
		var request = new MockHttpServletRequest();
		BrowserLoginFeedback.clear(request);
		assertEquals("", BrowserLoginFeedback.takeUsername(request));
		assertNull(request.getSession(false));
		request.setParameter("username", "reader");
		BrowserLoginFeedback.rememberUsername(request);
		BrowserLoginFeedback.clear(request);
		request.setParameter("error", "");
		assertEquals("", BrowserLoginFeedback.takeUsername(request));
	}

	@Test
	void testReauthenticationRedirectPreservesOnlySafeDestinationAndLogoutHasNoExpiryNotice() throws Exception {
		var responses = new BrowserResponses(mock(TemplateEngine.class));
		var request = new MockHttpServletRequest("GET", "/dashboard/weather/history");
		request.setQueryString("metric=ta&range=4d");
		var response = new MockHttpServletResponse();
		responses.login(request, response);
		String login = "/login?next=%2Fdashboard%2Fweather%2Fhistory%3Fmetric%3Dta%26range%3D4d";
		assertEquals(login, response.getRedirectedUrl());
		request.setRequestedSessionId("ended-session");
		request.setRequestedSessionIdValid(false);
		response = new MockHttpServletResponse();
		responses.login(request, response);
		assertEquals(login + "&reauthenticate", response.getRedirectedUrl());
		request.setMethod("POST");
		response = new MockHttpServletResponse();
		responses.login(request, response, false);
		assertEquals("/login", response.getRedirectedUrl());
	}
}
