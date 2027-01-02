package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.WeatherField;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.WeatherHistoryView;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.WeatherView;
import nl.tufa.poc.bme680.weather.domain.model.WeatherHistoryPage;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportProgress;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportStatus;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;

class ReadWeatherTest {
	private static final Instant NOW = Instant.parse("2026-10-25T02:00:00Z");
	private final WeatherRepository repository = mock(WeatherRepository.class);
	private final WeatherImportControl control = mock(WeatherImportControl.class);
	private final ReadWeather reads = new ReadWeather(repository, control, Clock.fixed(NOW, ZoneOffset.UTC), false);

	@Test
	void testCurrentUsesLatestStoredPointAndSeparatesDisabledEmptyAndDatabaseFailure() {
		when(repository.latest()).thenReturn(Optional.empty());
		assertEquals("Nog geen opgeslagen KNMI-waarneming", WeatherView.from(reads.current()).freshness());
		assertEquals("Import uitgeschakeld", WeatherView.from(reads.current()).importState());
		when(repository.latest()).thenThrow(new WeatherPersistenceFailure());
		assertEquals("Weergegevens tijdelijk niet beschikbaar", WeatherView.from(reads.current()).freshness());
	}

	@Test
	void testThirtyMinuteBoundaryAndFutureTimeDoNotUseReceiptAsSourceTime() {
		when(repository.latest()).thenReturn(Optional.of(WeatherFixtures.row(NOW.minusSeconds(1800))));
		var current = WeatherView.from(reads.current());
		assertEquals("Recente waarneming", current.freshness());
		assertEquals(1800, current.ageSeconds());
		assertEquals(16, current.cells().size());
		when(repository.latest()).thenReturn(Optional.of(WeatherFixtures.row(NOW.minusSeconds(1801))));
		assertEquals("Verouderde waarneming", WeatherView.from(reads.current()).freshness());
		when(repository.latest()).thenReturn(Optional.of(WeatherFixtures.row(NOW.plusSeconds(1))));
		assertEquals(0, WeatherView.from(reads.current()).ageSeconds());
		assertTrue(WeatherView.from(reads.current()).freshness().startsWith("Klokafwijking"));
	}

	@Test
	void testLaterSuccessClearsActiveErrorButNotGoodSourceTimeOrCurrentCard() {
		var progress = WeatherImportProgress.builder().activatedAt(NOW.minusSeconds(7200))
				.lastFailure("REMOTE_HTTP_406").lastFailureAt(NOW.minusSeconds(100))
				.lastSuccessfulImportAt(NOW.minusSeconds(200)).lastGoodMeasuredAt(NOW.minusSeconds(3600)).build();
		when(control.status()).thenReturn(new WeatherImportStatus(progress, NOW, null));
		when(repository.latest()).thenReturn(Optional.of(WeatherFixtures.row(NOW.minusSeconds(3600))));
		var current = WeatherView.from(reads.current());
		assertTrue(current.failure().contains("Importfout"));
		assertTrue(current.failure().contains("HTTP 406"));
		assertEquals("Verouderde waarneming", current.freshness());
		when(control.status()).thenReturn(new WeatherImportStatus(progress.toBuilder().lastSuccessfulImportAt(NOW).build(), NOW, null));
		assertEquals(null, WeatherView.from(reads.current()).failure());
		assertEquals(current.goodMeasuredAt(), WeatherView.from(reads.current()).goodMeasuredAt());
	}

	@Test
	void testImportStartAuthPauseAndStatusFailureRemainDistinctFromObservationAvailability() {
		var active = new ReadWeather(repository, control, Clock.fixed(NOW, ZoneOffset.UTC), true);
		when(repository.latest()).thenReturn(Optional.of(WeatherFixtures.row(NOW)));
		var progress = WeatherImportProgress.builder().build();
		when(control.status()).thenReturn(new WeatherImportStatus(progress, NOW, null));
		assertEquals("Import nog niet gestart", WeatherView.from(active.current()).importState());
		when(control.status()).thenReturn(new WeatherImportStatus(progress.toBuilder().activatedAt(NOW)
				.authenticationBlocked(true).build(), NOW, null));
		assertTrue(WeatherView.from(active.current()).importState().contains("authenticatiefout"));
		when(control.status()).thenReturn(new WeatherImportStatus(progress.toBuilder().activatedAt(NOW)
				.blockedUntil(NOW.plusSeconds(1200)).build(), NOW, null));
		assertTrue(WeatherView.from(active.current()).importState().startsWith("Import gepauzeerd"));
		when(control.status()).thenThrow(new WeatherPersistenceFailure());
		var current = WeatherView.from(active.current());
		assertTrue(current.available());
		assertEquals("Importstatus tijdelijk niet beschikbaar", current.importState());
	}

	@Test
	void testHistoryIsOneBoundedReadWithDefaultWindowOrOffsetAwareDstWindow() {
		when(repository.history(NOW.minusSeconds(86400), NOW, null, 600)).thenReturn(new WeatherHistoryPage(List.of(), null));
		assertEquals(WeatherParameter.ta, reads.history(null, null, null, null).parameter());
		verify(repository).history(NOW.minusSeconds(86400), NOW, null, 600);
		var from = Instant.parse("2026-10-25T00:30:00Z");
		var to = Instant.parse("2026-10-25T01:30:00Z");
		when(repository.history(from, to, null, 600)).thenReturn(new WeatherHistoryPage(List.of(), null));
		assertEquals(to, reads.history("pwc", "2026-10-25T02:30:00+02:00", "2026-10-25T02:30:00+01:00", null).to());
		verifyNoInteractions(control);
	}

	@Test
	void testInvalidOrExcessiveWindowsAreRejectedWithoutSilentlyTruncating() {
		for (String[] filters : new String[][] {
				{"invalid", null, null, null}, {"ta", null, null, "7d"},
				{"ta", NOW.toString(), null, null}, {"ta", "2026-01-01T00:00:00Z", "2026-01-06T00:00:00Z", null},
				{"ta", NOW.toString(), NOW.minusSeconds(1).toString(), null},
				{"ta", "2026-01-01T00:00:00.001Z", "2026-01-02T00:00:00Z", null},
				{"ta", "2026-01-01T00:00:00Z", "2026-01-02T00:00:00Z", "24h"}}) {
			assertThrows(RuntimeException.class, () -> reads.history(filters[0], filters[1], filters[2], filters[3]));
		}
		verifyNoInteractions(repository);
		when(repository.history(NOW.minusSeconds(86400), NOW, null, 600))
				.thenReturn(new WeatherHistoryPage(List.of(WeatherFixtures.row(NOW.minusSeconds(600))), NOW.minusSeconds(600)));
		assertThrows(IllegalArgumentException.class, () -> reads.history(null, null, null, null));
	}

	@Test
	void testFormattingPreservesZerosMissingStatesWindGapAndPrecipitationCodes() {
		assertEquals("21.12 °C", WeatherField.of(WeatherParameter.ta).display(new WeatherValue(new BigDecimal("21.125"), Status.PRESENT)));
		var cells = WeatherView.from(new ReadWeather.Current(WeatherFixtures.row(NOW), null, NOW, false, false, false)).cells();
		assertEquals("0 °", cells.get(0).value());
		assertEquals("0.00 m/s gerapporteerd", cells.get(1).value());
		assertEquals("0.00 mm", cells.get(6).value());
		assertTrue(cells.get(3).value().contains("NULL"));
		assertTrue(cells.get(12).value().contains("ontbreekt"));
		assertEquals("Onbruikbare bronwaarde", cells.get(14).value());
		assertEquals("Korrelsneeuw/-hagel (code 87)", cells.get(15).value());
		assertEquals("Onbekend neerslagtype (code 999)",
				WeatherField.of(WeatherParameter.pwc).display(new WeatherValue(new BigDecimal("999"), Status.UNKNOWN_CODE)));
	}

	@Test
	void testHistoryHasOnlySeparatePointsActualTimesAndExplicitGaps() {
		var rows = List.of(WeatherFixtures.row(NOW.minusSeconds(1800)), WeatherFixtures.row(NOW.minusSeconds(600)));
		var history = new ReadWeather.History(WeatherParameter.ta, NOW.minusSeconds(2400), NOW, rows);
		var view = WeatherHistoryView.from(history);
		assertEquals(2, view.points().size());
		assertTrue(view.rows().get(0).gap().contains("Meetgat"));
		assertTrue(view.rows().get(1).gap().contains("Meetgat"));
		assertEquals(null, view.trailingGap());
		assertTrue(view.rows().get(0).measuredAt().contains("+01:00"));
		var directions = WeatherHistoryView.from(new ReadWeather.History(WeatherParameter.dd, history.from(), history.to(), rows));
		assertEquals(2, directions.points().size()); // Owner confirmed dd=0 as north for this source.
		assertEquals("0", directions.minimum());
		assertTrue(directions.rows().stream().allMatch(row -> row.value().equals("0 °")));
		var categorical = WeatherHistoryView.from(new ReadWeather.History(WeatherParameter.pwc, history.from(), history.to(), rows));
		assertTrue(categorical.categorical());
		assertTrue(categorical.points().isEmpty());
		assertFalse(categorical.rows().isEmpty());
	}
}
