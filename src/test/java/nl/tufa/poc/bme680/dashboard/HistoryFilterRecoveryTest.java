package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.servlet.HandlerMapping;

import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException;
import nl.tufa.poc.bme680.dashboard.application.HistoryFilterException.Problem;
import nl.tufa.poc.bme680.dashboard.application.HistorySelection;
import nl.tufa.poc.bme680.dashboard.application.ReadHistoricalMeasurements;
import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryFilterRecovery;
import nl.tufa.poc.bme680.measurement.application.MeasurementAggregationLimitException;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.weather.domain.model.WeatherHistoryPage;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;

class HistoryFilterRecoveryTest {
	private final Instant now = Instant.parse("2026-10-25T12:00:00Z");
	private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

	@Test
	void testSensorValidationIdentifiesTheFieldWithoutReinterpretingOffsetsOrReachingStorage() {
		var reads = mock(ReadMeasurements.class);
		var service = new ReadHistoricalMeasurements(reads, clock, Duration.ofMinutes(5));
		var valid = Map.of("from", "2026-10-25T00:00:00Z", "to", "2026-10-25T03:00:00Z");
		var malformed = new java.util.HashMap<>(valid);
		malformed.put("from", "2026-10-25T02:30:00");
		assertEquals(Map.of("from", Problem.ISO_OFFSET),
				assertThrows(HistoryFilterException.class, () -> service.load("room", malformed, false)).getProblems());
		malformed.put("from", "2026-03-29T02:30:00+01:00");
		assertEquals(Map.of("from", Problem.AMSTERDAM_OFFSET),
				assertThrows(HistoryFilterException.class, () -> service.load("room", malformed, false)).getProblems());
		malformed.put("from", valid.get("to"));
		assertEquals(Map.of("to", Problem.ORDER),
				assertThrows(HistoryFilterException.class, () -> service.load("room", malformed, false)).getProblems());
		malformed.remove("to");
		assertEquals(Map.of("to", Problem.REQUIRED),
				assertThrows(HistoryFilterException.class, () -> service.load("room", malformed, false)).getProblems());
		verifyNoInteractions(reads);
	}

	@Test
	void testSampleAndPeriodLimitsPreserveConcreteBoundsButUnexpectedFailuresAreNotInputErrors() {
		var reads = mock(ReadMeasurements.class);
		var service = new ReadHistoricalMeasurements(reads, clock, Duration.ofMinutes(5));
		when(reads.series(any(), eq(Duration.ofMinutes(5)))).thenThrow(new MeasurementAggregationLimitException());
		var sample = assertThrows(HistoryFilterException.class, () -> service.load("room", Map.of("range", "7d"), false));
		assertEquals(Problem.SAMPLE_LIMIT, sample.getProblems().get("from"));
		assertEquals(now.minus(Duration.ofDays(7)), sample.getFrom());
		assertEquals(now, sample.getTo());
		var periods = assertThrows(HistoryFilterException.class,
				() -> HistorySelection.parse("room", Map.of("range", "24h", "period", "minute"), now, true));
		assertEquals(Problem.POINT_LIMIT, periods.getProblems().get("period"));
		assertEquals(now.minus(Duration.ofDays(1)), periods.getFrom());
		var unexpected = new IllegalStateException("Unexpected read failure");
		when(reads.series(any(), eq(Duration.ofMinutes(5)))).thenThrow(unexpected);
		assertSame(unexpected, assertThrows(IllegalStateException.class, () -> service.load("room", Map.of(), false)));
	}

	@Test
	void testWeatherLimitsAndWholeSecondsAreRecoverableWhilePersistenceFailureRemainsDistinct() {
		var repository = mock(WeatherRepository.class);
		var weather = new ReadWeather(repository, mock(WeatherImportControl.class), clock, false);
		var seconds = assertThrows(HistoryFilterException.class,
				() -> weather.history("ta", "2026-10-25T00:00:00.1Z", now.toString(), null));
		assertEquals(Map.of("from", Problem.WHOLE_SECONDS), seconds.getProblems());
		var length = assertThrows(HistoryFilterException.class,
				() -> weather.history("ta", now.minus(Duration.ofDays(5)).toString(), now.toString(), null));
		assertEquals(Problem.WINDOW_LENGTH, length.getProblems().get("from"));
		verifyNoInteractions(repository);
		when(repository.history(now.minus(Duration.ofDays(1)), now, null, 600))
				.thenReturn(new WeatherHistoryPage(List.of(), now.minusSeconds(600)));
		var points = assertThrows(HistoryFilterException.class, () -> weather.history("rh", null, null, "24h"));
		assertEquals(Problem.POINT_LIMIT, points.getProblems().get("to"));
		assertEquals(now, points.getTo());
		when(repository.history(now.minus(Duration.ofDays(1)), now, null, 600)).thenThrow(new WeatherPersistenceFailure());
		assertThrows(WeatherPersistenceFailure.class, () -> weather.history("rh", null, null, "24h"));
	}

	@Test
	void testRecoveryKeepsOnlyBoundedFilterValuesAndRoleAwareContextWithoutReadingOrRepairingInput() {
		var request = new MockHttpServletRequest("GET", "/monitor/dashboard/sources/room/periods");
		request.setContextPath("/monitor");
		request.setServletPath("/dashboard/sources/room/periods");
		request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("deviceId", "room"));
		request.setUserPrincipal(new UsernamePasswordAuthenticationToken("viewer", null,
				List.of(new SimpleGrantedAuthority("ROLE_USER"))));
		request.addHeader("HX-Request", "true");
		request.addParameter("metric", "humidity");
		request.addParameter("period", "month");
		request.addParameter("from", "2026-10-25T02:30:00");
		request.addParameter("to", "2026-10-25T03:30:00+01:00");
		request.addParameter("unrelated", "not-a-filter");
		var response = new MockHttpServletResponse();
		var result = HistoryFilterRecovery.view(new HistoryFilterException("from", Problem.ISO_OFFSET), request, response);
		assertEquals("dashboard/history-error :: content", result.getViewName());
		assertEquals(400, result.getStatus().value());
		var form = (HistoryFilterRecovery.Form) result.getModel().get("form");
		assertEquals("/monitor/dashboard/sources/room/periods", form.action());
		assertEquals("room", form.source());
		assertEquals("humidity", form.metric());
		assertEquals("month", form.period());
		assertEquals("2026-10-25T02:30:00", form.from());
		assertEquals("2026-10-25T03:30:00+01:00", form.to());
		assertTrue(form.errors().get("from").contains("ISO-8601 met UTC-offset"));
		assertEquals(true, result.getModel().get("canViewDashboard"));
		assertEquals(false, result.getModel().get("canManage"));
		assertEquals("no-store", response.getHeader("Cache-Control"));
		assertEquals("HX-Request", response.getHeader("Vary"));
		assertFalse(result.getModel().toString().contains("not-a-filter"));
	}
}
