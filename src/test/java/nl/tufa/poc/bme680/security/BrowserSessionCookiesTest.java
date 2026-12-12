package nl.tufa.poc.bme680.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;

import jakarta.servlet.FilterChain;

class BrowserSessionCookiesTest {
	@Test
	void testLegacyCookieIsExpiredEvenWhenDashboardRequestDoesNotCarryIt() throws Exception {
		var request = new MockHttpServletRequest("GET", "/dashboard/login");
		var response = new MockHttpServletResponse();
		var chain = mock(FilterChain.class);
		new BrowserSessionCookies().doFilter(request, response, chain);
		assertEquals(1, response.getCookies().length);
		var expiry = response.getCookies()[0];
		assertEquals("JSESSIONID", expiry.getName());
		assertEquals("/admin/ui", expiry.getPath());
		assertEquals(0, expiry.getMaxAge());
		assertTrue(expiry.isHttpOnly());
		assertEquals("Lax", expiry.getAttribute("SameSite"));
		verify(chain).doFilter(request, response);
	}

	@Test
	void testLogoutExpiresConfiguredRootAndRetainsConfiguredSecureFlag() {
		var servlet = new MockServletContext();
		servlet.getSessionCookieConfig().setPath("/");
		servlet.getSessionCookieConfig().setSecure(true);
		var request = new MockHttpServletRequest(servlet, "POST", "/dashboard/logout");
		var response = new MockHttpServletResponse();
		BrowserSessionCookies.expireRoot(request, response);
		var expiry = response.getCookies()[0];
		assertEquals("/", expiry.getPath());
		assertEquals(0, expiry.getMaxAge());
		assertTrue(expiry.getSecure());
		assertTrue(expiry.isHttpOnly());
		assertEquals("Lax", expiry.getAttribute("SameSite"));
	}

	@Test
	void testContextPathAndUiBoundariesDoNotChooseWrongLogin() throws Exception {
		var request = new MockHttpServletRequest("GET", "/monitor/dashboard");
		request.setContextPath("/monitor");
		assertEquals("/dashboard", BrowserResponses.uiRoot(request));
		var response = new MockHttpServletResponse();
		new BrowserSessionCookies().doFilter(request, response, mock(FilterChain.class));
		assertEquals("/monitor/admin/ui", response.getCookies()[0].getPath());
		request.setRequestURI("/monitor/dashboardish");
		assertEquals("/admin/ui", BrowserResponses.uiRoot(request));
		request.setRequestURI("/monitor/admin/ui");
		assertEquals("/admin/ui", BrowserResponses.uiRoot(request));
	}
}
