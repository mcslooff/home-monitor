package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.ui.ExtendedModelMap;

import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements;
import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.dashboard.application.SensorDirectory;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.DashboardTileView;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.DashboardUiController;
import nl.tufa.poc.bme680.measurement.application.MeasurementReadException;
import nl.tufa.poc.bme680.measurement.application.MeasurementSourceNotFoundException;
import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;

class DashboardUiControllerTest {
	private final ReadLiveMeasurements sensors = mock(ReadLiveMeasurements.class);
	private final ReadWeather weather = mock(ReadWeather.class);
	private final ReadRemeha remeha = mock(ReadRemeha.class);
	private final SensorDirectory directory = mock(SensorDirectory.class);
	private final DashboardUiController controller = new DashboardUiController(sensors, weather, remeha, directory);
	private final Instant now = Instant.parse("2026-12-30T12:00:00Z");

	@Test
	void testContinuationDoesNotReadOrDuplicateKnmiOrRemeha() {
		when(sensors.sources("A")).thenReturn(new ReadLiveMeasurements.Page(List.of(), null, now));
		var model = new ExtendedModelMap();
		assertEquals("dashboard/home", controller.home("A", model, new MockHttpServletRequest()));
		verify(sensors).sources("A");
		verifyNoInteractions(weather, remeha);
		assertTrue(((List<?>) model.get("sensorTiles")).isEmpty());
	}

	@Test
	void testIndependentSensorAndRemehaReadFailuresDoNotHideWeather() {
		when(sensors.sources(null)).thenThrow(new MeasurementReadException(MeasurementReadException.Reason.CAPACITY, null));
		when(weather.current()).thenReturn(new ReadWeather.Current(WeatherFixtures.row(now), null, now, false, false, false));
		when(remeha.current()).thenThrow(new RemehaSnapshotFailure(RemehaSnapshotFailure.Reason.READ));
		var model = new ExtendedModelMap();
		controller.home(null, model, new MockHttpServletRequest());
		assertEquals(7, ((DashboardTileView.Group) model.get("weatherTiles")).tiles().size());
		assertTrue(((DashboardTileView.Remeha) model.get("remehaTiles")).warning().contains("niet worden gelezen"));
		assertTrue(model.get("sensorWarning").toString().contains("niet worden gelezen"));
		verify(sensors).sources(null);
		verify(weather).current();
		verify(remeha).current();
	}
	@Test
	void testRegisteredSensorWithoutMeasurementsHasAnEmptyDashboardAlsoOnRefresh() {
		when(sensors.source("new-device")).thenThrow(new MeasurementSourceNotFoundException());
		when(directory.sensors()).thenReturn(List.of(new SensorDirectory.Sensor("new-device", "new-device", false)));
		var request = new MockHttpServletRequest("GET", "/dashboard/sources/new-device");
		request.addHeader("HX-Request", "true");
		var model = new ExtendedModelMap();
		assertEquals("dashboard/home :: content", controller.source("new-device", model, request));
		assertTrue(((List<?>) model.get("readings")).isEmpty());
		assertEquals("new-device", model.get("deviceId"));
		when(directory.sensors()).thenReturn(List.of());
		assertThrows(MeasurementSourceNotFoundException.class, () -> controller.source("new-device", new ExtendedModelMap(), request));
	}
}
