package nl.tufa.poc.bme680.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.dashboard.application.SensorDirectory;

class SensorNavigationModelTest {
	private final SensorDirectory directory = mock(SensorDirectory.class);
	private final SensorNavigationModel navigation = new SensorNavigationModel(directory);
	private final UsernamePasswordAuthenticationToken user = new UsernamePasswordAuthenticationToken(
			"viewer", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));

	@Test
	void testNoDirectoryReadForLiveRefreshApiOrNonUser() {
		var refresh = new MockHttpServletRequest("GET", "/dashboard/sources/room");
		refresh.addHeader("HX-Request", "true");
		assertTrue(navigation.sensors(user, refresh, new ExtendedModelMap()).isEmpty());
		assertTrue(navigation.sensors(user, new MockHttpServletRequest("GET", "/api/measurements"), new ExtendedModelMap()).isEmpty());
		assertTrue(navigation.sensors(null, new MockHttpServletRequest("GET", "/dashboard"), new ExtendedModelMap()).isEmpty());
		verifyNoInteractions(directory);
	}

	@Test
	void testFullWeatherResponseAndNormalPageExposeOnlyDirectoryMetadata() {
		var sensors = List.of(new SensorDirectory.Sensor("room", "Woonkamer", true));
		when(directory.sensors()).thenReturn(sensors);
		for (String path : List.of("/dashboard", "/dashboard/weather/history", "/account/passkeys")) {
			var request = new MockHttpServletRequest("GET", path);
			if (path.contains("weather")) request.addHeader("HX-Request", "true");
			assertEquals(sensors, navigation.sensors(user, request, new ExtendedModelMap()));
			assertEquals(sensors, request.getAttribute("navigationSensors"));
		}
	}

	@Test
	void testDirectoryFailurePreservesPageWithVisibleSafeFeedback() {
		when(directory.sensors()).thenThrow(new IllegalStateException("synthetic storage outage"));
		var model = new ExtendedModelMap();
		var request = new MockHttpServletRequest("GET", "/dashboard");
		assertTrue(navigation.sensors(user, request, model).isEmpty());
		assertEquals("Sensorlijst kon niet worden gelezen.", model.get("navigationSensorWarning"));
		assertEquals(model.get("navigationSensorWarning"), request.getAttribute("navigationSensorWarning"));
	}
}
