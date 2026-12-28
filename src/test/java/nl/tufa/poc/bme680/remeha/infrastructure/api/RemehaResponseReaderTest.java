package nl.tufa.poc.bme680.remeha.infrastructure.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField.Presence;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTimestamp;

class RemehaResponseReaderTest {
	private static final Instant COLLECTED = Instant.parse("2026-12-28T11:00:00Z");
	private final RemehaResponseReader reader = new RemehaResponseReader();

	@Test
	void testDashboardPreservesAppliancesZonesAndExactValues() throws IOException {
		var dashboard = reader.dashboard(fixture("dashboard.json"), COLLECTED);
		assertEquals(COLLECTED, dashboard.collectedAt());
		assertEquals(2, dashboard.appliances().size());
		var appliance = dashboard.appliances().getFirst();
		assertEquals("fixture-appliance-a", appliance.applianceId());
		assertNumber("1.2345678901234567890123456789", appliance.waterPressure().value());
		assertNumber("10.8134", appliance.gasCalorificValue().value());
		assertEquals("FutureThermalMode", appliance.activeThermalMode().value());
		assertEquals(Boolean.TRUE, appliance.capabilities().get("capabilityEnergyConsumption").value());
		assertEquals(Boolean.FALSE, appliance.capabilities().get("capabilityCooling").value());
		assertEquals(Presence.NULL, appliance.capabilities().get("capabilityFutureFlag").presence());
		assertFalse(appliance.capabilities().containsKey("capabilityAbsent"));
		var outdoor = appliance.outdoorTemperatureInformation().value();
		assertNumber("-1.125", outdoor.applianceOutdoorTemperature().value());
		assertEquals("FutureWeatherStatus", outdoor.cloudOutdoorTemperatureStatus().value());
		var climate = appliance.climateZones().value();
		assertEquals(2, climate.size());
		assertEquals("FutureDemand", climate.getFirst().activeComfortDemand().value());
		assertNumber("20.125", climate.getFirst().roomTemperature().value());
		assertNumber("20.5", climate.getFirst().setPoint().value());
		assertEquals(Boolean.FALSE, climate.getFirst().preHeat().value().enabled().value());
		assertTrue(climate.getFirst().temporaryOverride().value().endTime().value().sentinel());
		var dhw = appliance.hotWaterZones().value();
		assertEquals(2, dhw.size());
		assertEquals("FutureDhwStatus", dhw.getFirst().dhwStatus().value());
		assertNumber("58.5", dhw.getFirst().comfortSetPoint().value());
		assertNumber("60", dhw.getFirst().setPointRanges().value().reducedSetpointMax().value());
		assertNumber("1", dhw.getFirst().activeDwhTimeProgramNumber().value());
	}

	@Test
	void testMissingNullFalseZeroAndEmptyRemainDistinct() throws IOException {
		var dashboard = reader.dashboard(fixture("dashboard.json"), COLLECTED);
		var first = dashboard.appliances().getFirst();
		var second = dashboard.appliances().get(1);
		assertEquals(Presence.NULL, first.currentTimestamp().presence());
		assertEquals(Presence.MISSING, second.waterPressure().presence());
		assertEquals(Boolean.FALSE, second.applianceOnline().value());
		assertEquals(Presence.PRESENT, second.climateZones().presence());
		assertEquals(List.of(), second.climateZones().value());
		assertEquals(Presence.NULL, second.hotWaterZones().presence());
		assertEquals(Presence.NULL, first.hotWaterZones().value().getFirst().dhwTemperature().presence());
		assertNumber("0", first.hotWaterZones().value().get(1).dhwTemperature().value());
		assertEquals(Presence.MISSING, first.hotWaterZones().value().get(1).targetSetpoint().presence());
		assertEquals(List.of(), reader.dashboard(bytes("{\"appliances\":[]}"), COLLECTED).appliances());
		assertEquals(Presence.MISSING, reader.dashboard(
				bytes("{\"appliances\":[{\"applianceId\":\"a\"}]}"), COLLECTED)
				.appliances().getFirst().climateZones().presence());
	}

	@Test
	void testTimestampOffsetsPrecisionAndSentinels() throws IOException {
		var dashboard = reader.dashboard(fixture("dashboard.json"), COLLECTED);
		var sourceTime = dashboard.appliances().get(1).currentTimestamp().value();
		assertEquals("2026-12-28T10:00:00.123456789+01:00", sourceTime.source());
		assertEquals(Instant.parse("2026-12-28T09:00:00.123456789Z"), sourceTime.instant());
		assertFalse(sourceTime.sentinel());
		var sentinel = dashboard.appliances().getFirst().holidaySchedule().value().startTime().value();
		assertTrue(sentinel.sentinel());
		assertEquals("0001-01-01T00:00:00Z", sentinel.source());
		assertNull(sentinel.instant());
		assertThrows(IllegalArgumentException.class,
				() -> new RemehaTimestamp("0001-01-01T00:00:00Z", COLLECTED, false));
	}

	@Test
	void testEnergyResponsePreservesPeriodsInsteadOfInventingTotals() throws IOException {
		var response = reader.energy(fixture("energy.json"));
		assertEquals(2, response.data().size());
		assertEquals("2026-12-27T00:00:00+01:00", response.startDateTimeUsed().value().source());
		var first = response.data().getFirst();
		assertEquals(Instant.parse("2026-12-26T23:00:00Z"), first.timeStamp().instant());
		assertNumber("12.345678901234567890123456789", first.heatingEnergyConsumed().value());
		assertNumber("2.5", first.hotWaterEnergyConsumed().value());
		assertNumber("0", first.coolingEnergyConsumed().value());
		assertEquals(Presence.NULL, first.coolingEnergyDelivered().presence());
		assertEquals(Presence.MISSING, response.data().get(1).hotWaterEnergyConsumed().presence());
		assertEquals(List.of(), reader.energy(bytes("{\"data\":[]}")).data());
	}

	@Test
	void testTechnicalMetadataPreservesAllGatewaysWithoutFallbacks() throws IOException {
		var response = reader.technicalDetails(fixture("technical-details.json"));
		assertEquals("Fixture appliance", response.applianceName().value());
		assertEquals(2, response.internetConnectedGateways().value().size());
		var second = response.internetConnectedGateways().value().get(1);
		assertEquals(Presence.NULL, second.hardwareVersion().presence());
		assertEquals(Presence.MISSING, second.softwareVersion().presence());
		assertEquals(Presence.MISSING, reader.technicalDetails(bytes("{}")).internetConnectedGateways().presence());
	}

	@Test
	void testRejectsMalformedStructureTypesAndDuplicateIdentities() {
		for (String payload : List.of(
				"", "{", "null", "[]", "{}", "{\"appliances\":null}", "{\"appliances\":{}}",
				"{\"appliances\":[null]}", "{\"appliances\":[],\"appliances\":[]}",
				"{\"appliances\":[]} {}",
				"{\"appliances\":[{\"applianceId\":null}]}",
				"{\"appliances\":[{\"applianceId\":\" \"}]}",
				"{\"appliances\":[{\"applianceId\":\"a\"},{\"applianceId\":\"a\"}]}",
				dashboardProperty("\"waterPressure\":\"1.4\""),
				dashboardProperty("\"applianceOnline\":1"),
				dashboardProperty("\"capabilityCooling\":\"false\""),
				dashboardProperty("\"climateZones\":{}"),
				dashboardProperty("\"outdoorTemperatureInformation\":[]"),
				dashboardProperty("\"currentTimestamp\":\"2026-12-28T10:00:00\""),
				dashboardProperty("\"currentTimestamp\":\"private-source-value\""),
				dashboardProperty("\"climateZones\":[{\"climateZoneId\":\"z\",\"applianceId\":\"other\"}]"),
				dashboardProperty("\"hotWaterZones\":[{\"hotWaterZoneId\":\"z\",\"applianceId\":\"a\"},"
						+ "{\"hotWaterZoneId\":\"z\",\"applianceId\":\"a\"}]"))) {
			var failure = assertThrows(InvalidRemehaResponseException.class,
					() -> reader.dashboard(bytes(payload), COLLECTED));
			assertEquals("Invalid or oversized Remeha API response", failure.getMessage());
			assertNull(failure.getCause());
			assertEquals(0, failure.getSuppressed().length);
		}
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(null, COLLECTED));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(bytes("{\"appliances\":[]}"), null));
	}

	@Test
	void testRejectsInvalidOrDuplicateEnergyPeriods() {
		for (String payload : List.of(
				"{}", "{\"data\":null}", "{\"data\":[{}]}",
				"{\"data\":[{\"timeStamp\":\"0001-01-01T00:00:00Z\"}]}",
				"{\"data\":[{\"timeStamp\":\"2026-12-28T00:00:00Z\",\"heatingEnergyConsumed\":false}]}",
				"{\"data\":[{\"timeStamp\":\"2026-12-28T00:00:00Z\"},"
						+ "{\"timeStamp\":\"2026-12-28T01:00:00+01:00\"}]}")) {
			assertThrows(InvalidRemehaResponseException.class, () -> reader.energy(bytes(payload)));
		}
	}

	@Test
	void testBoundsBytesDepthStringsNumbersAndCollections() {
		assertThrows(InvalidRemehaResponseException.class,
				() -> reader.dashboard(new byte[RemehaResponseReader.MAX_RESPONSE_BYTES + 1], COLLECTED));
		var padded = "{\"appliances\":[]}";
		assertNotNull(reader.dashboard(bytes(padded + " ".repeat(
				RemehaResponseReader.MAX_RESPONSE_BYTES - padded.length())), COLLECTED));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(bytes(
				dashboardProperty("\"houseName\":\"" + "x".repeat(RemehaResponseReader.MAX_STRING_LENGTH + 1) + "\"")), COLLECTED));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(bytes(
				dashboardProperty("\"future\":" + "[".repeat(30) + "0" + "]".repeat(30))), COLLECTED));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(bytes(
				dashboardProperty("\"waterPressure\":" + "1".repeat(101))), COLLECTED));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(bytes(
				dashboardProperty("\"waterPressure\":1e100000")), COLLECTED));
		var appliances = new ArrayList<String>();
		for (int i = 0; i <= RemehaResponseReader.MAX_APPLIANCES; i++) {
			appliances.add("{\"applianceId\":\"a" + i + "\"}");
		}
		assertNotNull(reader.dashboard(bytes("{\"appliances\":[" + String.join(",",
				appliances.subList(0, RemehaResponseReader.MAX_APPLIANCES)) + "]}"), COLLECTED));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(bytes(
				"{\"appliances\":[" + String.join(",", appliances) + "]}"), COLLECTED));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(bytes(dashboardProperty(
				"\"climateZones\":[" + String.join(",", Collections.nCopies(
						RemehaResponseReader.MAX_ZONES_PER_TYPE + 1, "{}")) + "]")), COLLECTED));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.energy(bytes("{\"data\":["
				+ String.join(",", Collections.nCopies(RemehaResponseReader.MAX_ENERGY_PERIODS + 1, "{}")) + "]}")));
		assertThrows(InvalidRemehaResponseException.class, () -> reader.technicalDetails(bytes(
				"{\"internetConnectedGateways\":[" + String.join(",", Collections.nCopies(
						RemehaResponseReader.MAX_GATEWAYS + 1, "{}")) + "]}")));
	}

	@Test
	void testAcceptsCollectionLimitsAndRejectsOversizedHotWaterLists() {
		var climate = new ArrayList<String>();
		var hotWater = new ArrayList<String>();
		for (int i = 0; i < RemehaResponseReader.MAX_ZONES_PER_TYPE; i++) {
			climate.add("{\"climateZoneId\":\"c" + i + "\",\"applianceId\":\"a\"}");
			hotWater.add("{\"hotWaterZoneId\":\"h" + i + "\",\"applianceId\":\"a\"}");
		}
		var dashboard = reader.dashboard(bytes(dashboardProperty("\"climateZones\":[" + String.join(",", climate)
				+ "],\"hotWaterZones\":[" + String.join(",", hotWater) + "]")), COLLECTED);
		assertEquals(RemehaResponseReader.MAX_ZONES_PER_TYPE,
				dashboard.appliances().getFirst().climateZones().value().size());
		assertEquals(RemehaResponseReader.MAX_ZONES_PER_TYPE,
				dashboard.appliances().getFirst().hotWaterZones().value().size());
		hotWater.add("{\"hotWaterZoneId\":\"extra\",\"applianceId\":\"a\"}");
		assertThrows(InvalidRemehaResponseException.class, () -> reader.dashboard(bytes(
				dashboardProperty("\"hotWaterZones\":[" + String.join(",", hotWater) + "]")), COLLECTED));

		var periods = new ArrayList<String>();
		for (int i = 0; i < RemehaResponseReader.MAX_ENERGY_PERIODS; i++) {
			periods.add("{\"timeStamp\":\"" + COLLECTED.plusSeconds(i * 86400L) + "\"}");
		}
		assertEquals(RemehaResponseReader.MAX_ENERGY_PERIODS,
				reader.energy(bytes("{\"data\":[" + String.join(",", periods) + "]}")).data().size());
		assertEquals(RemehaResponseReader.MAX_GATEWAYS, reader.technicalDetails(bytes(
				"{\"internetConnectedGateways\":[" + String.join(",", Collections.nCopies(
						RemehaResponseReader.MAX_GATEWAYS, "{}")) + "]}")).internetConnectedGateways().value().size());
		assertNotNull(reader.dashboard(bytes(dashboardProperty("\"houseName\":\""
				+ "x".repeat(RemehaResponseReader.MAX_STRING_LENGTH) + "\"")), COLLECTED));
	}

	@Test
	void testCollectionsAndFieldStatesAreImmutable() throws IOException {
		var dashboard = reader.dashboard(fixture("dashboard.json"), COLLECTED);
		var first = dashboard.appliances().getFirst();
		assertThrows(UnsupportedOperationException.class, () -> dashboard.appliances().clear());
		assertThrows(UnsupportedOperationException.class, () -> first.climateZones().value().clear());
		assertThrows(UnsupportedOperationException.class, () -> first.capabilities().put("x", RemehaField.present(true)));
		var mutable = new ArrayList<>(dashboard.appliances());
		var copy = new RemehaDashboard(COLLECTED, mutable);
		mutable.clear();
		assertEquals(2, copy.appliances().size());
		assertThrows(IllegalArgumentException.class, () -> new RemehaField<>(Presence.PRESENT, null));
		assertThrows(IllegalArgumentException.class, () -> new RemehaField<>(Presence.MISSING, 1));
		assertEquals(Map.of(), dashboard.appliances().get(1).capabilities());
	}

	private String dashboardProperty(String property) {
		return "{\"appliances\":[{\"applianceId\":\"a\"," + property + "}]}";
	}

	private byte[] fixture(String name) throws IOException {
		try (var stream = getClass().getResourceAsStream("/remeha/" + name)) {
			assertNotNull(stream);
			return stream.readAllBytes();
		}
	}

	private byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

	private void assertNumber(String expected, BigDecimal actual) {
		assertEquals(0, new BigDecimal(expected).compareTo(actual));
	}
}
