package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.servlet.view.RedirectView;

import nl.tufa.poc.bme680.dashboard.application.HistorySelection;
import nl.tufa.poc.bme680.dashboard.application.ReadHistoricalMeasurements;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryUiController;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryView;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;

class HistoryUiControllerTest {
	@Test
	void testRelativeFullPageRedirectPinsBoundsAndSuppressesModelWithoutDuplicatingContextPath() throws Exception {
		var service = mock(ReadHistoricalMeasurements.class);
		var parameters = new LinkedMultiValueMap<String, String>();
		parameters.add("range", "7d");
		var page = page(Map.of("range", "7d"), false);
		when(service.load("Room", Map.of("range", "7d"), false)).thenReturn(page);
		var controller = new HistoryUiController(service);
		var request = new MockHttpServletRequest("GET", "/monitor/dashboard/sources/Room/history");
		request.setContextPath("/monitor");
		request.setServletPath("/dashboard/sources/Room/history");
		var response = new MockHttpServletResponse();
		var redirect = assertInstanceOf(RedirectView.class,
				controller.history("Room", parameters, new ExtendedModelMap(), request, response));
		redirect.render(Map.of("browserUsername", "not-for-redirect"), request, response);
		assertEquals("/monitor/dashboard/sources/Room/history?metric=temperature&from=2026-10-18T12:00:00Z&to=2026-10-25T12:00:00Z&preset=7d",
				response.getRedirectedUrl());
	}

	@Test
	void testHtmxPushesConcreteUrlWhileNoJavascriptQuickLinksRetainMetricAndAggregation() {
		for (boolean periods : List.of(false, true)) {
			Map<String, String> filters = periods ? Map.of("range", "1h", "metric", "humidity", "period", "hour")
					: Map.of("range", "1h", "metric", "humidity");
			var service = mock(ReadHistoricalMeasurements.class);
			when(service.load("Room", filters, periods)).thenReturn(page(filters, periods));
			var parameters = new LinkedMultiValueMap<String, String>();
			filters.forEach(parameters::add);
			String route = "/dashboard/sources/Room/" + (periods ? "periods" : "history");
			var request = new MockHttpServletRequest("GET", route);
			request.setServletPath(route);
			request.addHeader("HX-Request", "true");
			var response = new MockHttpServletResponse();
			var model = new ExtendedModelMap();
			assertEquals("dashboard/history :: content",
					new HistoryUiController(service).history("Room", parameters, model, request, response));
			var history = assertInstanceOf(HistoryView.class, model.get("history"));
			assertEquals(history.links().canonical(), response.getHeader("HX-Push-Url"));
			assertFalse(history.links().canonical().contains("range="));
			assertEquals("1h", history.preset());
			assertEquals(4, history.quickRanges().size());
			for (var quick : history.quickRanges()) {
				assertTrue(quick.url().startsWith(route + "?metric=humidity&range="));
				assertEquals(periods, quick.url().contains("period=hour"));
				assertFalse(quick.url().contains("from="));
				assertFalse(quick.url().contains("to="));
			}
		}
	}

	@Test
	void testPinnedPresetIsPresentationMetadataAndSurvivesNavigationWithoutRecomputingBounds() {
		for (boolean periods : List.of(false, true)) {
			var dataFilters = Map.of("from", "2026-10-24T12:00:00Z", "to", "2026-10-25T12:00:00Z");
			var service = mock(ReadHistoricalMeasurements.class);
			when(service.load("Room", dataFilters, periods)).thenReturn(page(dataFilters, periods));
			for (String preset : List.of("24h", "custom", "1h")) {
				var parameters = new LinkedMultiValueMap<String, String>();
				dataFilters.forEach(parameters::add);
				parameters.add("preset", preset);
				String route = "/dashboard/sources/Room/" + (periods ? "periods" : "history");
				var request = new MockHttpServletRequest("GET", route);
				request.setServletPath(route);
				var model = new ExtendedModelMap();
				assertEquals("dashboard/history", new HistoryUiController(service).history("Room", parameters, model,
						request, new MockHttpServletResponse()));
				var history = assertInstanceOf(HistoryView.class, model.get("history"));
				assertEquals(preset.equals("24h") ? "24h" : "custom", history.preset());
				assertEquals("2026-10-24T12:00:00Z", history.selection().window().from().toString());
				assertEquals("2026-10-25T12:00:00Z", history.selection().window().to().toString());
				for (String url : List.of(history.links().history(), history.links().periods(), history.links().canonical(),
						history.links().previous(), history.links().nextWindow())) {
					assertFalse(url.contains("range="));
					assertEquals(preset.equals("24h"), url.contains("preset=24h"));
				}
			}
		}
	}

	private ReadHistoricalMeasurements.Page page(Map<String, String> filters, boolean periods) {
		var now = Instant.parse("2026-10-25T12:00:00Z");
		var selection = HistorySelection.parse("Room", filters, now, periods);
		return new ReadHistoricalMeasurements.Page(selection,
				new MeasurementSeries(selection.window(), MeasurementBucketPeriod.RAW, Duration.ofMinutes(5), List.of(), List.of()), now);
	}
}
