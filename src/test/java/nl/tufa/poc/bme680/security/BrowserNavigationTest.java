package nl.tufa.poc.bme680.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.view.RedirectView;

import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyLoginSettings;

class BrowserNavigationTest {
	@Test
	void testLandingUsesAllowedDestinationThenRoleBasedDefaultWithoutGrantingRoles() {
		var user = authentication("USER");
		var admin = authentication("ADMIN");
		var combined = authentication("USER", "ADMIN");
		assertEquals("/dashboard", BrowserNavigation.landing(user, ""));
		assertEquals("/admin/ui", BrowserNavigation.landing(admin, ""));
		assertEquals("/dashboard", BrowserNavigation.landing(combined, ""));
		assertEquals("/login", BrowserNavigation.landing(authentication("SENSOR"), "/dashboard"));
		assertEquals("/dashboard", BrowserNavigation.landing(user, "/admin/ui/users"));
		assertEquals("/admin/ui", BrowserNavigation.landing(admin, "/dashboard/weather"));
		assertEquals("/admin/ui/users?role=USER", BrowserNavigation.landing(combined, "/admin/ui/users?role=USER"));
	}

	@Test
	void testDestinationPolicyRetainsOnlyBoundedReadOnlyRoutesAndNonSecretFilterKeys() {
		String history = "/dashboard/sources/living-room/history?metric=humidity&from=2026-12-19T00%3A00%3A00Z&to=2026-12-20T00%3A00%3A00Z";
		assertEquals(history, BrowserNavigation.safeTarget(history));
		assertEquals(history + "&preset=24h", BrowserNavigation.safeTarget(history + "&preset=24h"));
		assertEquals("/dashboard/weather/history?range=4d", BrowserNavigation.safeTarget("/dashboard/weather/history?range=4d"));
		assertEquals("/admin/ui/users/7/roles", BrowserNavigation.safeTarget("/admin/ui/users/7/roles"));
		assertEquals("/admin/ui/remeha", BrowserNavigation.safeTarget("/admin/ui/remeha"));
		assertEquals("/admin/ui/remeha?result=validate", BrowserNavigation.safeTarget("/admin/ui/remeha?result=validate"));
		assertEquals("/dashboard/remeha", BrowserNavigation.safeTarget("/dashboard/remeha"));
		assertEquals("/dashboard/remeha/history", BrowserNavigation.safeTarget("/dashboard/remeha/history"));
		assertEquals("/dashboard/sensors/history", BrowserNavigation.safeTarget("/dashboard/sensors/history"));
		assertEquals("/dashboard/remeha/YQ/history?metric=WATER_PRESSURE&range=24h",
				BrowserNavigation.safeTarget("/dashboard/remeha/YQ/history?metric=WATER_PRESSURE&range=24h"));
		assertEquals("/dashboard/remeha/YQ/energy?granularity=MONTHLY",
				BrowserNavigation.safeTarget("/dashboard/remeha/YQ/energy?granularity=MONTHLY"));
		String remeha = "/dashboard/remeha/YQ/history?selection=ROOM_TEMPERATURE%3AYg&from=2026-10-25T02%3A30"
				+ "&to=2026-10-25T04%3A00&fromOffset=%2B02%3A00&toOffset=&before=2026-10-25T01%3A00Z";
		assertEquals(remeha, BrowserNavigation.safeTarget(remeha));
		String energy = "/dashboard/remeha/YQ/energy?granularity=DAILY&series=HOT_WATER_DELIVERED&range=7d&fromOffset=&toOffset=";
		assertEquals(energy, BrowserNavigation.safeTarget(energy));
		for (String rejected : List.of("https://example.test/dashboard", "//example.test/dashboard",
				"/dashboard#fragment", "/dashboard/../admin/ui", "/admin/ui/assets/admin.js",
				"/admin/ui/mqtt-identities/7/credentials", "/admin/ui/users?password=not-retained",
				"/admin/ui/users/7/roles?nonce=not-retained", "/dashboard?after=a&after=b",
				"/admin/ui/remeha?password=not-retained", "/admin/ui/remeha/validate",
				"/dashboard/remeha/YQ/history?token=not-retained", "/dashboard/remeha/YQ/energy?nonce=not-retained",
				"/dashboard?after=%0A", "/dashboard?after=" + "a".repeat(1025), "/unknown")) {
			assertEquals("", BrowserNavigation.safeTarget(rejected));
		}
	}

	@Test
	void testGetContextSurvivesButMutationRequestsNeverSaveParametersOrBodies() {
		var get = new MockHttpServletRequest("GET", "/dashboard/sources/living-room/history");
		get.setQueryString("metric=humidity&range=7d");
		assertEquals("/dashboard/sources/living-room/history?metric=humidity&range=7d", BrowserNavigation.requestTarget(get));
		var post = new MockHttpServletRequest("POST", "/admin/ui/users/7/roles");
		post.setQueryString("role=USER");
		post.setParameter("next", "/admin/ui/users");
		assertEquals("", BrowserNavigation.requestTarget(post));
		assertEquals("/login", BrowserNavigation.loginUrl(post, BrowserNavigation.requestTarget(post)));
		get.setContextPath("/home-monitor");
		assertEquals("/home-monitor/login?next=%2Fdashboard", BrowserNavigation.loginUrl(get, "/dashboard"));
	}

	@Test
	void testLoginRedirectsKeepContextPathExactlyOnceAndDoNotExposeViewModel() throws Exception {
		var controller = new BrowserLoginController(
				new PasskeyLoginSettings(false, "https://pai01.home:8443"));
		var request = new MockHttpServletRequest("GET", "/home-monitor/admin/ui/login");
		request.setContextPath("/home-monitor");
		request.setServletPath("/admin/ui/login");
		var response = new MockHttpServletResponse();
		controller.legacyLogin(request).render(Map.of("browserUsername", "not-for-redirect"), request, response);
		assertEquals("/home-monitor/login?next=%2Fadmin%2Fui", response.getRedirectedUrl());
		var destination = assertInstanceOf(RedirectView.class, controller.login("/dashboard/weather",
				authentication("USER"), new ExtendedModelMap(), request));
		response = new MockHttpServletResponse();
		destination.render(Map.of("browserUsername", "not-for-redirect"), request, response);
		assertEquals("/home-monitor/dashboard/weather", response.getRedirectedUrl());
	}

	private Authentication authentication(String... roles) {
		return UsernamePasswordAuthenticationToken.authenticated("test-account", null,
				Arrays.stream(roles).map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList());
	}
}
