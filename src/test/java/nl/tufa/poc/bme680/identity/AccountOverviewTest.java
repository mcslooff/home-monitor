package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;

import nl.tufa.poc.bme680.identity.infrastructure.web.AccountOverview;
import nl.tufa.poc.bme680.identity.infrastructure.web.AccountOverview.Section;
import nl.tufa.poc.bme680.security.BrowserNavigation;

class AccountOverviewTest {
	@Test
	void testEncodedFiltersRoundTripThroughDetailsAndReturnWithContextPathExactlyOnce() {
		var list = request("GET", "/admin/ui/users");
		list.setContextPath("/monitor");
		list.addParameter("q", "Room + A & B");
		list.addParameter("role", "SENSOR");
		list.addParameter("status", "enabled");
		var first = AccountOverview.from(list, Section.HTTP);
		assertEquals("q=Room+%2B+A+%26+B&role=SENSOR&status=enabled", first.token());
		assertEquals("/monitor/admin/ui/users?" + first.token(), first.list());
		assertTrue(first.link("/7").startsWith("/monitor/admin/ui/users/7?overview="));
		var detail = request("GET", "/admin/ui/users/7");
		detail.setContextPath("/monitor");
		detail.addParameter("overview", first.token());
		var restored = AccountOverview.from(detail, Section.HTTP);
		assertEquals(first, restored);
		assertEquals("/admin/ui/users?" + first.token() + "&result=roles",
				restored.afterSuccess("/admin/ui/users/7?result=roles"));
		assertNull(list.getSession(false));
		assertNull(detail.getSession(false));
	}

	@Test
	void testTwoTabsRemainIndependentAndPostAccountFieldsDoNotBecomeNavigationContext() {
		var session = new MockHttpSession();
		var first = request("GET", "/admin/ui/mqtt-identities");
		first.setSession(session);
		first.addParameter("q", "living");
		first.addParameter("kind", "DEVICE");
		first.addParameter("status", "enabled");
		var second = request("GET", "/admin/ui/mqtt-identities");
		second.setSession(session);
		second.addParameter("q", "service");
		second.addParameter("kind", "SERVICE");
		second.addParameter("status", "disabled");
		var a = AccountOverview.from(first, Section.MQTT);
		var b = AccountOverview.from(second, Section.MQTT);
		var post = request("POST", "/admin/ui/mqtt-identities/7/enabled");
		post.setSession(session);
		post.addParameter("overview", a.token());
		post.addParameter("username", "different-account");
		post.addParameter("nonce", "not-a-navigation-field");
		post.addParameter("enabled", "false");
		var submitted = AccountOverview.from(post, Section.MQTT);
		assertEquals(a, submitted);
		assertEquals("/admin/ui/mqtt-identities?q=living&kind=DEVICE&status=enabled&result=enabled",
				submitted.afterSuccess("/admin/ui/mqtt-identities/7?result=enabled"));
		assertEquals("/admin/ui/mqtt-identities?q=service&kind=SERVICE&status=disabled", b.list());
		assertFalse(submitted.token().contains("different-account"));
		assertFalse(submitted.token().contains("not-a-navigation-field"));
		assertFalse(session.getAttributeNames().hasMoreElements());
	}

	@Test
	void testUnknownDuplicateOversizedAndInvalidContextFallsBackToTheFixedLocalOverview() {
		for (String token : List.of("next=another-place", "q=room&nonce=not-a-filter", "q=a&q=b",
				"q=" + "a".repeat(65), "role=OWNER", "status=unknown", "kind=DEVICE", "q=%", "q=%0A")) {
			var request = request("GET", "/admin/ui/users/7");
			request.addParameter("overview", token);
			var overview = AccountOverview.from(request, Section.HTTP);
			assertFalse(overview.active());
			assertEquals("/admin/ui/users", overview.list());
			assertEquals("/admin/ui/users/7", overview.link("/7"));
		}
		var duplicate = request("GET", "/admin/ui/users/7");
		duplicate.addParameter("overview", "q=a", "q=b");
		assertFalse(AccountOverview.from(duplicate, Section.HTTP).active());
	}

	@Test
	void testDirectLinksAndLoginReturnRemainReadOnlyAndUseExistingDefaultNavigation() {
		var direct = AccountOverview.from(request("GET", "/admin/ui/users/7"), Section.HTTP);
		assertEquals("/admin/ui/users/7?result=roles", direct.afterSuccess("/admin/ui/users/7?result=roles"));
		assertEquals("", direct.loginNext());
		assertThrows(IllegalArgumentException.class, () -> direct.link("/7/unknown"));
		var list = request("GET", "/admin/ui/users");
		list.addParameter("q", "operator");
		list.addParameter("role", "ADMIN");
		var filtered = AccountOverview.from(list, Section.HTTP);
		String detail = filtered.link("/7");
		assertEquals(detail, BrowserNavigation.safeTarget(detail));
		assertEquals(filtered.link("/7/roles"), BrowserNavigation.safeTarget(filtered.link("/7/roles")));
		assertTrue(filtered.loginNext().startsWith("&next=%2Fadmin%2Fui%2Fusers%3F"));
		assertEquals("/login?accountChanged", filtered.afterSuccess("/login?accountChanged"));
	}

	private MockHttpServletRequest request(String method, String path) {
		var request = new MockHttpServletRequest(method, path);
		request.setServletPath(path);
		return request;
	}
}
