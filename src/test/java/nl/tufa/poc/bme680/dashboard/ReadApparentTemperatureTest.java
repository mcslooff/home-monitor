package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.application.ReadApparentTemperature;
import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements;
import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature.Status;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.ApparentTemperatureView;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.DashboardTileView;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.LiveReadingView;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.WeatherView;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;
import nl.tufa.poc.bme680.weather.domain.model.StoredWeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherSource;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;

class ReadApparentTemperatureTest {
	private static final Instant NOW = Instant.parse("2027-01-01T10:00:00Z");
	private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

	@Test
	void testIndoorOptInIsExactNotLabelBasedAndNeedsNoExtraRead() {
		var reads = mock(ReadMeasurements.class);
		var row = sensor("living-room", NOW.minusSeconds(301));
		var other = row.toBuilder().deviceId("outside").build(); // Same label is not a placement declaration.
		when(reads.sources(null)).thenReturn(new MeasurementSourcePage(List.of(row, other), null));
		var service = new ReadLiveMeasurements(reads, CLOCK, Duration.ofMinutes(5), Set.of("living-room"));
		var page = service.sources(null);
		var indoor = LiveReadingView.from(page.readings().getFirst());
		var group = DashboardTileView.sensor(indoor);
		assertEquals("20,7", indoor.apparentTemperature().value());
		assertEquals(8, group.tiles().size());
		assertEquals("Binnen · indicatief", group.tiles().getLast().note());
		assertEquals("/dashboard/sources/living-room#apparent-temperature", group.tiles().getLast().path());
		assertEquals(row.measuredAt().toString(), group.timestamp());
		assertTrue(indoor.stale());
		assertEquals(301, indoor.ageSeconds());
		assertNull(page.readings().getLast().apparentTemperature());
		assertEquals(7, DashboardTileView.sensor(LiveReadingView.from(page.readings().getLast())).tiles().size());
		verify(reads).sources(null);
		verifyNoMoreInteractions(reads); // No per-tile queries; absent stored IAQ inputs do not require reference reads.
		when(reads.latest("living-room")).thenReturn(row);
		assertEquals(indoor.apparentTemperature(), LiveReadingView.from(service.source("living-room").readings().getFirst()).apparentTemperature());
		verify(reads).latest("living-room");
		verifyNoMoreInteractions(reads);
	}

	@Test
	void testIndoorCanBeDisabledAndFutureAndOutsideRangeDoNotChangeSourceTimesOrStoredDerivatives() {
		var reads = mock(ReadMeasurements.class);
		var row = sensor("living-room", NOW.plusSeconds(5));
		when(reads.latest("living-room")).thenReturn(row);
		var disabled = new ReadLiveMeasurements(reads, CLOCK, Duration.ofMinutes(5), Set.of());
		assertNull(disabled.source("living-room").readings().getFirst().apparentTemperature());
		var enabled = new ReadLiveMeasurements(reads, CLOCK, Duration.ofMinutes(5), Set.of("living-room"));
		var reading = enabled.source("living-room").readings().getFirst();
		assertTrue(reading.future());
		assertEquals(Duration.ZERO, reading.age());
		assertEquals("20,7", LiveReadingView.from(reading).apparentTemperature().value());
		assertNull(row.calculated()); // No insertion of new results into existing stored derivatives.
		var outside = row.toBuilder().temperature(new BigDecimal("35.000001")).build();
		when(reads.latest("living-room")).thenReturn(outside);
		var view = DashboardTileView.sensor(LiveReadingView.from(enabled.source("living-room").readings().getFirst()));
		assertEquals(outside.measuredAt().toString(), view.timestamp());
		assertEquals("—", view.tiles().getLast().value());
		assertFalse(view.tiles().getLast().available());
		assertTrue(view.warning().contains("toekomst"));
		assertThrows(IllegalArgumentException.class,
				() -> new ReadLiveMeasurements(reads, CLOCK, Duration.ofMinutes(5), Set.of("not/a/device")));
	}

	@Test
	void testWeatherUsesOneStoredSourceTimeMeanWindNotGustAndPreservesFreshnessWithoutAdditionalReads() {
		var repository = mock(WeatherRepository.class);
		var control = mock(WeatherImportControl.class);
		var reads = new ReadWeather(repository, control, CLOCK, false);
		for (Instant time : List.of(NOW.minusSeconds(1801), NOW.plusSeconds(1))) {
			var stored = weather(time);
			when(repository.latest()).thenReturn(Optional.of(stored));
			var current = reads.current();
			var view = WeatherView.from(current);
			assertEquals("-0,2", view.apparentTemperature().value());
			assertEquals(time.toString(), view.sourceMeasuredAt());
			assertEquals(time.toString(), DashboardTileView.weather(current).timestamp());
			assertTrue(view.freshness().startsWith(time.isAfter(NOW) ? "Klokafwijking" : "Verouderde"));
		}
		org.mockito.Mockito.verify(repository, org.mockito.Mockito.times(2)).latest();
		org.mockito.Mockito.verify(control, org.mockito.Mockito.times(2)).status();
		verifyNoMoreInteractions(repository, control);
		assertEquals("-0,2", ApparentTemperatureView.from(ReadApparentTemperature.weather(weather(NOW))).value());
	}

	@Test
	void testWeatherFieldStatusesMissingWrongStationAndUnusableNumbersNeverFallBackToGustOrOtherTimes() {
		assertEquals(Status.MISSING_INPUT, ReadApparentTemperature.weather(null).status());
		var stored = weather(NOW);
		for (var parameter : List.of(WeatherParameter.ta, WeatherParameter.rh, WeatherParameter.ff)) {
			for (var status : WeatherValue.Status.values()) {
				if (status == WeatherValue.Status.PRESENT) { continue; }
				var fields = new EnumMap<>(stored.observation().values());
				fields.put(parameter, new WeatherValue(new BigDecimal("5"), status));
				var value = ReadApparentTemperature.weather(withFields(stored, fields));
				assertEquals(status == WeatherValue.Status.MISSING_PARAMETER || status == WeatherValue.Status.NULL_VALUE
						? Status.MISSING_INPUT : Status.UNUSABLE_INPUT, value.status());
				assertNull(value.celsius());
			}
			var fields = new EnumMap<>(stored.observation().values());
			fields.remove(parameter);
			assertEquals(Status.MISSING_INPUT, ReadApparentTemperature.weather(withFields(stored, fields)).status());
			fields.put(parameter, new WeatherValue(null, WeatherValue.Status.PRESENT));
			assertEquals(Status.UNUSABLE_INPUT, ReadApparentTemperature.weather(withFields(stored, fields)).status());
		}
		var wrongStation = new WeatherObservation("another-station", NOW, NOW, stored.observation().values());
		assertEquals(Status.UNUSABLE_INPUT, ReadApparentTemperature.weather(
				new StoredWeatherObservation(stored.source(), wrongStation, null, stored.fieldReceivedAt())).status());
		var otherSource = new WeatherSource("OTHER", "other", stored.source().stationId(), "Other", BigDecimal.ZERO, BigDecimal.ZERO, 1);
		assertEquals(Status.UNUSABLE_INPUT, ReadApparentTemperature.weather(
				new StoredWeatherObservation(otherSource, stored.observation(), null, stored.fieldReceivedAt())).status());
		var fields = new EnumMap<>(stored.observation().values());
		fields.put(WeatherParameter.ff, new WeatherValue(new BigDecimal("20.000001"), WeatherValue.Status.PRESENT));
		assertEquals(Status.OUTSIDE_DISPLAY_RANGE, ReadApparentTemperature.weather(withFields(stored, fields)).status());
		fields.put(WeatherParameter.ff, new WeatherValue(new BigDecimal("-1"), WeatherValue.Status.PRESENT));
		assertEquals(Status.UNUSABLE_INPUT, ReadApparentTemperature.weather(withFields(stored, fields)).status());
	}

	private Measurement sensor(String id, Instant time) {
		return new Measurement(id, "Woonkamer", time, NOW, new BigDecimal("21"), new BigDecimal("50"),
				new BigDecimal("1013"), BigDecimal.TEN, new BigDecimal("3.3"));
	}

	private StoredWeatherObservation weather(Instant time) {
		var stored = WeatherFixtures.row(time);
		var values = new EnumMap<>(stored.observation().values());
		values.put(WeatherParameter.ta, new WeatherValue(new BigDecimal("5"), WeatherValue.Status.PRESENT));
		values.put(WeatherParameter.rh, new WeatherValue(new BigDecimal("80"), WeatherValue.Status.PRESENT));
		values.put(WeatherParameter.ff, new WeatherValue(new BigDecimal("5"), WeatherValue.Status.PRESENT));
		values.put(WeatherParameter.gff, new WeatherValue(new BigDecimal("19"), WeatherValue.Status.PRESENT));
		return withFields(stored, values);
	}

	private StoredWeatherObservation withFields(StoredWeatherObservation stored, EnumMap<WeatherParameter, WeatherValue> fields) {
		var observation = stored.observation();
		return new StoredWeatherObservation(stored.source(), new WeatherObservation(observation.stationId(), observation.measuredAt(),
				observation.receivedAt(), fields), stored.lastSupplementedAt(), stored.fieldReceivedAt());
	}
}
