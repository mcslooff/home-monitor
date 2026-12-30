package nl.tufa.poc.bme680.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

class BrowserUiModelTest {
	@Test
	void testNavigationSectionUsesTheServerPathWithoutContextOrFilterParameters() {
		var model = new BrowserUiModel();
		for (String context : List.of("", "/monitor")) {
			for (String path : List.of("/dashboard", "/dashboard/", "/dashboard/sources/room",
					"/dashboard/sources/room/history", "/dashboard/sources/room/periods",
					"/dashboard/sources/weather/history", "/dashboard/weather", "/dashboard/weather/",
					"/dashboard/weather/history", "/dashboard/remeha", "/dashboard/remeha/YQ/history",
					"/dashboard/remeha/YQ/energy", "/admin/ui", "/admin/ui/users")) {
				for (boolean servletPath : List.of(true, false)) {
					var request = new MockHttpServletRequest("GET", context + path);
					request.setContextPath(context);
					if (servletPath) {
						request.setServletPath(path);
					}
					request.setQueryString("metric=humidity&range=24h");
					assertEquals(path.replaceFirst("/$", ""), model.path(request));
					assertEquals(path.startsWith("/admin/ui") ? "admin"
							: path.startsWith("/dashboard/weather") ? "weather"
							: path.startsWith("/dashboard/remeha") ? "remeha" : "dashboard", model.section(request));
				}
			}
		}
	}

	@Test
	void testNavigationRoleFlagsRemainIndependent() {
		var model = new BrowserUiModel();
		var user = authentication("USER");
		var admin = authentication("ADMIN");
		var combined = authentication("USER", "ADMIN");
		assertTrue(model.canViewDashboard(user));
		assertFalse(model.canManage(user));
		assertFalse(model.canViewDashboard(admin));
		assertTrue(model.canManage(admin));
		assertTrue(model.canViewDashboard(combined));
		assertTrue(model.canManage(combined));
		assertFalse(model.canViewDashboard(authentication("SENSOR")));
		assertFalse(model.canManage(authentication("SENSOR")));
		assertFalse(model.canViewDashboard(null));
		assertFalse(model.canManage(null));
	}

	private UsernamePasswordAuthenticationToken authentication(String... roles) {
		return new UsernamePasswordAuthenticationToken("viewer", null, java.util.Arrays.stream(roles)
				.map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList());
	}
}
