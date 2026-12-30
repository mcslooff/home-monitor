package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore.Outcome;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaReadingView;

class RemehaReadingViewTest {
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");
	private static final String KEY = RemehaReadingKey.of("fixture");

	@Test
	void testHighlightsKeepEveryZoneAndDoNotTurnMissingOrNullIntoZero() {
		var reading = current("""
				{"appliances":[{"applianceId":"fixture","waterPressure":0,"waterPressureOK":false,"operatingMode":"standby",
				"climateZones":[{"climateZoneId":"one","applianceId":"fixture","name":"Woonkamer",
				  "roomTemperature":21.4,"setPoint":22,"activeComfortDemand":"none"},
				 {"climateZoneId":"two","applianceId":"fixture","name":"Slaapkamer","roomTemperature":null}],
				"hotWaterZones":[{"hotWaterZoneId":"water","applianceId":"fixture","name":"Boiler","targetSetpoint":60}]}]}
				""", NOW.minusSeconds(480), Outcome.SUCCESS, true);
		var device = RemehaReadingView.current(reading).devices().getFirst();
		assertEquals(List.of("Woonkamer", "Slaapkamer"), device.climate().stream().map(RemehaReadingView.Zone::name).toList());
		assertEquals(2, device.highlights().size());
		assertEquals(List.of("Temperatuur", "Ingesteld", "Warmtevraag"),
				device.climate().getFirst().highlights().stream().map(RemehaReadingView.Cell::shortLabel).toList());
		var pressure = device.highlights().stream().filter(c -> "WATER_PRESSURE".equals(c.metric())).findFirst().orElseThrow();
		assertEquals("0", pressure.value());
		assertTrue(pressure.available());
		assertEquals("pressure", pressure.icon());
		assertEquals("Nee", device.cells().stream().filter(c -> c.label().startsWith("Waterdruk akkoord")).findFirst().orElseThrow().value());
		var second = device.climate().get(1);
		assertEquals(3, second.highlights().size());
		assertEquals("Geen waarde (null)", second.highlights().getFirst().value());
		assertFalse(second.highlights().getFirst().available());
		assertEquals("Niet aangeleverd", second.highlights().get(1).value());
		assertFalse(second.highlights().get(1).available());
		assertEquals("Boiler", device.hotWater().getFirst().name());
		assertFalse(device.hotWater().getFirst().highlights().getFirst().available());
		assertEquals("60", device.hotWater().getFirst().highlights().get(1).value());
	}

	@Test
	void testAgeUsesReadableUnitsAndNeverMakesFutureOrOldDataLookFresh() {
		long[] seconds = {0, 59, 60, 120, 480, 3600, 86400, 172800};
		String[] ages = {"minder dan een minuut geleden", "minder dan een minuut geleden", "1 minuut geleden",
				"2 minuten geleden", "8 minuten geleden", "1 uur geleden", "1 dag geleden", "2 dagen geleden"};
		for (int i = 0; i < seconds.length; i++) {
			var view = RemehaReadingView.current(current("{\"appliances\":[]}", NOW.minusSeconds(seconds[i]), Outcome.SUCCESS, true));
			assertEquals(ages[i], view.collectionAge());
			assertEquals(seconds[i] > 1800, !view.warnings().isEmpty());
			assertTrue(view.renderedAt().contains("+01:00"));
		}
		var future = RemehaReadingView.current(current("{\"appliances\":[]}", NOW.plusSeconds(60), Outcome.SUCCESS, true));
		assertEquals("Tijd ligt in de toekomst", future.collectionAge());
		assertTrue(future.warnings().getFirst().contains("toekomst"));
	}

	@Test
	void testOperationalWarningsAreIndependentOfRecentCollectionAndDoNotInventOnlineStatus() {
		for (var outcome : Outcome.values()) {
			var view = RemehaReadingView.current(current("{\"appliances\":[{\"applianceId\":\"fixture\"}]}",
					NOW.minusSeconds(60), outcome, true));
			boolean abnormal = outcome != Outcome.SUCCESS && outcome != Outcome.RUNNING && outcome != Outcome.WAITING;
			assertEquals(abnormal, !view.warnings().isEmpty(), outcome.name());
			assertEquals(outcome == Outcome.AUTHENTICATION || outcome == Outcome.DISABLED, view.needsManagement());
			assertEquals("Online-status niet beschikbaar", view.devices().getFirst().online());
		}
		var disabled = RemehaReadingView.current(current("{\"appliances\":[]}", NOW.minusSeconds(60), Outcome.SUCCESS, false));
		assertTrue(disabled.warnings().getFirst().contains("staat uit"));
		assertTrue(disabled.needsManagement());
	}

	@Test
	void testSourceAgeAndMissingSnapshotStaySeparateFromCollectionAge() {
		var value = current("""
				{"appliances":[{"applianceId":"fixture","currentTimestamp":"2026-12-28T12:00:00Z","applianceOnline":false}]}
				""", NOW.minusSeconds(60), Outcome.SUCCESS, true);
		var view = RemehaReadingView.current(value);
		assertEquals("1 minuut geleden", view.collectionAge());
		assertEquals("2 dagen geleden", view.devices().getFirst().sourceAge());
		assertEquals("Offline (volgens provider)", view.devices().getFirst().online());
		var empty = new ReadRemeha.Current(value.status(), null, NOW, Duration.ofMinutes(30), true);
		assertEquals("Niet beschikbaar", RemehaReadingView.current(empty).collectionAge());
		assertTrue(RemehaReadingView.current(empty).devices().isEmpty());
	}

	@Test
	void testEnergyFailureHasItsOwnVisibleNoticeAfterDashboardSuccess() {
		var current = current("{\"appliances\":[]}", NOW.minusSeconds(60), Outcome.SUCCESS, true);
		var status = new RemehaEnergyRepository.PollStatus(RemehaEnergyRepository.Outcome.TRANSPORT, NOW, NOW, null);
		var energy = new ReadRemeha.Energy(current, KEY, Granularity.DAILY, NOW.minusSeconds(86400), NOW,
				List.of(), status, null);
		var view = RemehaReadingView.energy(energy);
		assertTrue(view.current().warnings().isEmpty());
		assertEquals("TRANSPORT", view.outcome());
		assertTrue(view.notice().contains("niet gelukt"));
	}

	private ReadRemeha.Current current(String json, Instant collectedAt, Outcome outcome, boolean available) {
		var snapshot = new RemehaSnapshot("fixture-source",
				new RemehaResponseReader().dashboard(json.getBytes(StandardCharsets.UTF_8), collectedAt));
		var status = new RemehaCollectionStore.Status("fixture-source", outcome, collectedAt, collectedAt, NOW, null, 0);
		return new ReadRemeha.Current(status, snapshot, NOW, Duration.ofMinutes(30), available);
	}
}
