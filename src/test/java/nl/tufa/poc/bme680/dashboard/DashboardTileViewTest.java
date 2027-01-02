package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements;
import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.DashboardTileView;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.LiveReadingView;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;

class DashboardTileViewTest {
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");

	@Test
	void testSensorUsesOneStoredRowAndStoredDewpointWithDirectHistoryLinks() {
		var row = new Measurement("sensor", "Woonkamer", NOW.minusSeconds(30), NOW,
				new BigDecimal("21.125"), new BigDecimal("48"), new BigDecimal("1018"),
				BigDecimal.ZERO, new BigDecimal("3.310"));
		var calculated = AirProperties.builder().version(1).dewPoint(new BigDecimal("123.456")).build();
		var reading = new ReadLiveMeasurements.Reading(row, Duration.ofSeconds(30), false, false, calculated);
		var view = DashboardTileView.sensor(LiveReadingView.from(reading));
		assertEquals("Sensor · Woonkamer", view.label());
		assertEquals(NOW.minusSeconds(30).toString(), view.timestamp());
		assertEquals("30-12-2026 11:59:30", view.fallbackTime());
		assertEquals(7, view.tiles().size());
		assertEquals("21,12", view.tiles().getFirst().value());
		assertEquals("0", view.tiles().get(3).value());
		assertEquals("", view.tiles().get(3).note());
		assertTrue(view.tiles().get(3).available());
		assertEquals("123,46", view.tiles().get(5).value());
		assertEquals("", view.tiles().get(5).note());
		assertEquals("/dashboard/sources/sensor", view.tiles().get(5).path());
		assertEquals("IAQ", view.tiles().getLast().label());
		assertEquals("/dashboard/sources/sensor#iaq", view.tiles().getLast().path());
		assertEquals("iaq-missing", view.tiles().getLast().indicatorClass());
		assertEquals("/dashboard/sources/sensor/history?metric=air_pressure", view.tiles().get(2).path());
		assertEquals(new BigDecimal("21.125000"), row.temperature());
	}

	@Test
	void testUnavailableCalculatedSensorValueIsNotAZeroAndFutureTimeIsFlagged() {
		var row = new Measurement("sensor", "Boven", NOW.plusSeconds(5), NOW, BigDecimal.TEN, BigDecimal.TEN,
				BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO);
		var reading = new ReadLiveMeasurements.Reading(row, Duration.ZERO, false, true, AirProperties.builder().build());
		var view = DashboardTileView.sensor(LiveReadingView.from(reading));
		assertEquals("—", view.tiles().getLast().value());
		assertFalse(view.tiles().getLast().available());
		assertEquals("", view.tiles().getLast().unit());
		assertTrue(view.warning().contains("toekomst"));
	}

	@Test
	void testWeatherUsesSourceTimestampAndSeaLevelNotStationPressureAndShowsZeroAsNorth() {
		var stored = WeatherFixtures.row(NOW.minusSeconds(600));
		var view = DashboardTileView.weather(new ReadWeather.Current(stored, null, NOW, false, false, false));
		assertEquals(NOW.minusSeconds(600).toString(), view.timestamp());
		assertEquals("0", view.tiles().get(2).value());
		assertTrue(view.tiles().get(2).available());
		assertEquals("0 bft", view.tiles().get(2).indication().text());
		assertEquals("0", view.tiles().get(3).value());
		assertEquals("N", view.tiles().get(3).indication().text());
		assertEquals("Noord", view.tiles().get(3).indication().meaning());
		assertEquals("", view.tiles().get(3).note());
		assertTrue(view.tiles().get(3).available());
		assertFalse(view.tiles().get(1).available());
		assertEquals("pp", view.tiles().get(5).key());
		assertEquals("Zeeniveau", view.tiles().get(5).note());
		assertEquals(7, view.tiles().size());
		assertEquals("apparent-temperature", view.tiles().getLast().key());
		assertEquals("Buiten · schaduw", view.tiles().getLast().note());
		assertEquals("/dashboard/weather#apparent-temperature", view.tiles().getLast().path());
		assertEquals("—", view.tiles().getLast().value());
		assertFalse(view.tiles().getLast().available());
		assertEquals("Afgelopen uur", view.tiles().get(4).note());
		assertTrue(view.warning().contains("uitgeschakeld"));
	}

	@Test
	void testWindIndicationsUseUnroundedTypedMeanSpeedAndDirectionFromTheSameStoredRow() {
		for (var time : List.of(NOW.minusSeconds(1801), NOW.plusSeconds(5))) {
			var view = DashboardTileView.weather(new ReadWeather.Current(WeatherFixtures.windRow(time, "348.749999", "5.499999"),
					null, NOW, true, false, false));
			var speed = view.tiles().get(2);
			assertEquals("5,5", speed.value());
			assertEquals("m/s", speed.unit());
			assertEquals("3 bft", speed.indication().text()); // gff=19 would incorrectly give 8 bft.
			assertEquals("Windkracht 3 Beaufort", speed.indication().meaning());
			assertEquals("/dashboard/weather/history?metric=ff", speed.path());
			var direction = view.tiles().get(3);
			assertEquals("349", direction.value());
			assertEquals("NNW", direction.indication().text());
			assertEquals("/dashboard/weather/history?metric=dd", direction.path());
			assertEquals(time.toString(), view.timestamp());
			assertTrue(view.warning().contains(time.isAfter(NOW) ? "Klokafwijking" : "Verouderde"));
			assertEquals(2, view.tiles().stream().filter(tile -> tile.indication() != null).count());
			assertTrue(view.tiles().stream().allMatch(tile -> tile.indicatorClass() == null));
		}
	}

	@Test
	void testWeatherReadFailureHasNoInventedValuesOrCurrentTimestamp() {
		var view = DashboardTileView.weather(new ReadWeather.Current(null, null, NOW, true, true, true));
		assertTrue(view.tiles().isEmpty());
		assertNull(view.timestamp());
		assertTrue(view.warning().contains("niet worden gelezen"));
	}

	@Test
	void testRemehaKeepsEveryApplianceAndZoneInStableIdentityOrderWithoutRepeatingDeviceValues() {
		var view = DashboardTileView.remeha(current("""
				{"appliances":[{"applianceId":"z","houseName":"Boven"},
				{"applianceId":"a","houseName":"Beneden","waterPressure":0,"operatingMode":"standby",
				 "climateZones":[
				  {"climateZoneId":"two","applianceId":"a","name":"Slaapkamer","roomTemperature":null},
				  {"climateZoneId":"one","applianceId":"a","name":"Woonkamer","roomTemperature":21.25,"setPoint":22,"activeComfortDemand":"false"}],
				 "hotWaterZones":[{"hotWaterZoneId":"water","applianceId":"a","name":"Boiler","dhwTemperature":54}]}]}
				"""));
		assertEquals(List.of("Remeha · Beneden", "Remeha · Boven"), view.groups().stream().map(DashboardTileView.Group::label).toList());
		var first = view.groups().getFirst();
		assertEquals(2, first.tiles().size());
		assertEquals(3, first.subgroups().size());
		assertEquals("Klimaatzone · Woonkamer", first.subgroups().getFirst().label());
		assertEquals("false", first.subgroups().getFirst().tiles().getLast().value());
		assertTrue(first.subgroups().getFirst().tiles().getLast().available());
		assertEquals("", first.subgroups().getFirst().tiles().getLast().unit());
		assertEquals("0", first.tiles().getLast().value());
		assertTrue(first.subgroups().get(1).tiles().stream().noneMatch(DashboardTileView.Tile::available));
		assertEquals(1, first.subgroups().getLast().tiles().size());
		String history = first.subgroups().getFirst().tiles().getFirst().path();
		assertEquals("/dashboard/remeha/" + RemehaReadingKey.of("a") + "/history?metric=ROOM_TEMPERATURE&zone="
				+ RemehaReadingKey.of("one"), history);
		assertEquals(NOW.minusSeconds(60).toString(), first.timestamp());
		assertTrue(view.warning().contains("staat uit"));
	}

	@Test
	void testEmptyRemehaDoesNotInventDefaultApplianceOrZone() {
		var view = DashboardTileView.remeha(current("{\"appliances\":[]}"));
		assertTrue(view.groups().isEmpty());
		assertTrue(view.empty().contains("Andere bronnen"));
	}

	@Test
	void testRemehaStatusWordBoundariesArePresentationOnlyAndProviderNotesAreRemoved() {
		for (var sample : List.of(List.of("CentralHeating", "Central Heating"), List.of("heatingActive", "heating Active"),
				List.of("Heating", "Heating"), List.of("ABC", "A B C"))) {
			var view = DashboardTileView.remeha(current("""
					{"appliances":[{"applianceId":"a","operatingMode":"%s",
					  "climateZones":[{"applianceId":"a","climateZoneId":"one","activeComfortDemand":"%s"}]}]}
					""".formatted(sample.getFirst(), sample.getFirst())));
			var mode = view.groups().getFirst().tiles().getFirst();
			var demand = view.groups().getFirst().subgroups().getFirst().tiles().getLast();
			assertEquals(sample.getLast(), mode.value());
			assertEquals(sample.getLast(), demand.value());
			assertEquals("", mode.note());
			assertEquals("", demand.note());
		}
	}

	@Test
	void testAvailableIaqGetsShortNoteButMissingIaqKeepsItsReason() {
		var row = new Measurement("sensor", "Woonkamer", NOW, NOW, BigDecimal.TEN, BigDecimal.TEN,
				BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("3.3"));
		var score = new nl.tufa.poc.bme680.measurement.domain.model.IndicativeIaq.Value(
				nl.tufa.poc.bme680.measurement.domain.model.IndicativeIaq.Status.AVAILABLE, 50, BigDecimal.TEN, BigDecimal.ONE, null);
		var tile = DashboardTileView.sensor(LiveReadingView.from(new ReadLiveMeasurements.Reading(
				row, Duration.ZERO, false, false, AirProperties.builder().build(), score))).tiles().getLast();
		assertEquals("IAQ", tile.label());
		assertEquals("lager is beter", tile.note());
		assertEquals("iaq-band-0", tile.indicatorClass());
		var missing = DashboardTileView.sensor(LiveReadingView.from(new ReadLiveMeasurements.Reading(
				row, Duration.ZERO, false, false, AirProperties.builder().build()))).tiles().getLast();
		assertEquals("Gecompenseerde gasweerstand ontbreekt", missing.note());
	}

	private ReadRemeha.Current current(String json) {
		var snapshot = new RemehaSnapshot("fixture", new RemehaResponseReader().dashboard(json.getBytes(StandardCharsets.UTF_8), NOW.minusSeconds(60)));
		var status = new RemehaCollectionStore.Status("fixture", RemehaCollectionStore.Outcome.SUCCESS, NOW, NOW, NOW, null, 0);
		return new ReadRemeha.Current(status, snapshot, NOW, Duration.ofMinutes(30), false);
	}
}
