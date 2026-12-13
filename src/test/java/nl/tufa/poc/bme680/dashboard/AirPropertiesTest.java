package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;

class AirPropertiesTest {
	@Test
	void testTemperateAndWarmValuesMatchIndependentPsychrolibReference() {
		// PsychroLib 2.5.0 SI reference; wet-bulb solver tolerance there is 0.001 C.
		var mild = AirProperties.from(row("20", "50", "1013.25"));
		close(13.7833696643, mild.wetBulb(), 0.001);
		close(9.2723922882, mild.dewPoint(), 1e-6);
		close(38.5517413800, mild.enthalpy(), 1e-6);
		close(8.6433749297, mild.absoluteHumidity(), 1e-6);
		close(1.1694018500, mild.vaporPressureDeficit(), 1e-6);
		close(20.9411213891, mild.humidex(), 1e-6);
		close(15.6483587650, mild.wbgtShade(), 0.001);
		close(49.4162074454, mild.saturationDegree(), 1e-6);
		var warm = AirProperties.from(row("30", "50", "1013.25"));
		close(22.0052355571, warm.wetBulb(), 0.001);
		close(18.4466398560, warm.dewPoint(), 1e-6);
		close(64.2115291746, warm.enthalpy(), 1e-6);
		close(15.1741715297, warm.absoluteHumidity(), 1e-6);
		close(2.1230151218, warm.vaporPressureDeficit(), 1e-6);
		close(36.2389728989, warm.humidex(), 1e-6);
		close(24.4036648899, warm.wbgtShade(), 0.001);
		close(48.9299533047, warm.saturationDegree(), 1e-6);
	}

	@Test
	void testMeasuredPressureChangesOnlyPressureDependentProperties() {
		var sea = AirProperties.from(row("30", "50", "1013.25"));
		var altitude = AirProperties.from(row("30", "50", "800"));
		close(21.4707234117, altitude.wetBulb(), 0.001);
		close(73.5303588749, altitude.enthalpy(), 1e-6);
		close(48.6369431706, altitude.saturationDegree(), 1e-6);
		assertTrue(altitude.wetBulb().compareTo(sea.wetBulb()) < 0);
		assertTrue(altitude.enthalpy().compareTo(sea.enthalpy()) > 0);
		assertEquals(sea.dewPoint(), altitude.dewPoint());
		assertEquals(sea.absoluteHumidity(), altitude.absoluteHumidity());
		assertEquals(sea.vaporPressureDeficit(), altitude.vaporPressureDeficit());
		assertEquals(sea.humidex(), altitude.humidex());
	}

	@Test
	void testSaturationAndZeroHumidityDoNotInventVaporOrFiniteDryDewPoint() {
		for (String temperature : java.util.List.of("-10", "0", "20", "60")) {
			var full = AirProperties.from(row(temperature, "100", "1013.25"));
			close(Double.parseDouble(temperature), full.dewPoint(), 1e-6);
			close(Double.parseDouble(temperature), full.wetBulb(), 1e-6);
			close(0, full.vaporPressureDeficit(), 1e-12);
			close(100, full.saturationDegree(), 1e-9);
			var dry = AirProperties.from(row(temperature, "0", "1013.25"));
			assertNull(dry.dewPoint());
			close(0, dry.absoluteHumidity(), 0);
			close(0, dry.saturationDegree(), 0);
			close(1.006 * Double.parseDouble(temperature), dry.enthalpy(), 1e-9);
		}
	}

	@Test
	void testFreezingUsesExplicitIceReferenceAndNotALiquidDewPoint() {
		var ice = AirProperties.from(row("-10", "50", "1013.25"));
		close(-17.5813717452, ice.dewPoint(), 1e-6);
		close(-11.6376022099, ice.wetBulb(), 0.001);
		close(-8.0773522965, ice.enthalpy(), 1e-6);
	}

	@Test
	void testUnsupportedInputEnvelopeHasNoFabricatedCalculatedValues() {
		for (String temperature : java.util.List.of("-273.15", "-40.01", "60.01", "99999999999999.999999")) {
			var missing = AirProperties.from(row(temperature, "50", "1013.25"));
			assertTrue(values(missing).stream().allMatch(java.util.Objects::isNull));
			assertEquals(1, missing.version());
			assertNull(missing.compensatedGasResistance());
		}
		for (String pressure : java.util.List.of("0.000001", "299.99", "1100.01", "99999999999999.999999")) {
			var missing = AirProperties.from(row("20", "50", pressure));
			assertTrue(values(missing).stream().allMatch(java.util.Objects::isNull));
		}
	}

	@Test
	void testGasCompensationUsesUnroundedHumidityAndHandlesZeroAndMaximumRawResistance() {
		var row = row("20", "50", "1013.25").toBuilder().gasResistance(new BigDecimal("100")).build();
		var result = AirProperties.from(row);
		assertEquals(row.gasResistance().multiply(BigDecimal.valueOf(Math.exp(
				0.03 * result.absoluteHumidity().doubleValue()))).setScale(6, java.math.RoundingMode.HALF_EVEN),
				result.stored().compensatedGasResistance());
		// Independent fixed reference: exp(0.03 * 8.643374929713517) * 100.
		close(129.6024170575, result.stored().compensatedGasResistance(), 0.000001);
		var dry = row.toBuilder().humidity(BigDecimal.ZERO).build();
		assertEquals(dry.gasResistance(), AirProperties.from(dry).stored().compensatedGasResistance());
		var maximum = row("60", "100", "300").toBuilder()
				.gasResistance(new BigDecimal("99999999999999.999999")).build();
		var compensated = AirProperties.from(maximum).stored().compensatedGasResistance();
		assertTrue(compensated.compareTo(new BigDecimal("100000000000000")) > 0);
		assertTrue(compensated.compareTo(new BigDecimal("1000000000000000000")) < 0);
		assertEquals(6, compensated.scale());
		assertTrue(compensated.precision() <= 24);
	}

	@Test
	void testEnvelopeEdgesAndPhaseTransitionNeverProduceNonfiniteOrImpossibleTemperatures() {
		for (String temperature : java.util.List.of("-40", "-0.01", "0", "0.01", "20", "60")) {
			for (String humidity : java.util.List.of("0", "0.000001", "50", "100")) {
				for (String pressure : java.util.List.of("300", "1013.25", "1100")) {
					var result = AirProperties.from(row(temperature, humidity, pressure));
					assertTrue(values(result).stream().filter(java.util.Objects::nonNull).allMatch(v -> Double.isFinite(v.doubleValue())));
					if (result.wetBulb() != null) {
						assertTrue(result.wetBulb().doubleValue() <= Double.parseDouble(temperature) + 1e-6);
						assertTrue(result.wbgtShade().doubleValue() >= result.wetBulb().doubleValue() - 1e-6);
					}
					assertTrue(result.saturationDegree().doubleValue() >= 0);
					assertTrue(result.saturationDegree().doubleValue() <= 100 + 1e-9);
				}
			}
		}
	}

	private java.util.List<BigDecimal> values(AirProperties value) {
		return Arrays.asList(value.wetBulb(), value.dewPoint(), value.enthalpy(), value.absoluteHumidity(),
				value.vaporPressureDeficit(), value.humidex(), value.wbgtShade(), value.saturationDegree());
	}

	private void close(double expected, BigDecimal actual, double tolerance) {
		assertNotNull(actual);
		assertEquals(expected, actual.doubleValue(), tolerance);
	}

	private Measurement row(String temperature, String humidity, String pressure) {
		return new Measurement("room", "Room", Instant.parse("2026-12-13T10:00:00Z"), Instant.parse("2026-12-13T10:00:01Z"),
				new BigDecimal(temperature), new BigDecimal(humidity), new BigDecimal(pressure), BigDecimal.ONE, BigDecimal.ONE);
	}
}
