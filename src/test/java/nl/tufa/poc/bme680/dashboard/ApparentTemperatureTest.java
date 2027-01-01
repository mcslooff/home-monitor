package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature;
import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature.Model;
import nl.tufa.poc.bme680.dashboard.domain.model.ApparentTemperature.Status;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.ApparentTemperatureView;

class ApparentTemperatureTest {
	@Test
	void testIssueReferenceExamplesAndIndependentBomTablePoint() {
		// Fixed reference examples from #181; not a copy of the production formula.
		assertRounded("20.7", ApparentTemperature.indoor(decimal("21"), decimal("50")));
		assertRounded("30.3", ApparentTemperature.indoor(decimal("28"), decimal("70")));
		assertRounded("-0.2", ApparentTemperature.outdoorShade(decimal("5"), decimal("80"), decimal("5")));
		// BOM conversion table: 30 C, 0% RH and calm -> 26 C.
		assertRounded("26.0", ApparentTemperature.outdoorShade(decimal("30"), BigDecimal.ZERO, BigDecimal.ZERO));
		// BOM table: 25 C, 50% RH, calm -> 26 C (whole-degree table precision).
		assertEquals(26, ApparentTemperature.outdoorShade(decimal("25"), decimal("50"), BigDecimal.ZERO)
				.celsius().setScale(0, RoundingMode.HALF_EVEN).intValueExact());
	}

	@Test
	void testHpaScalingAndWindMetresPerSecondWithoutIntermediateUiRounding() {
		var dry = ApparentTemperature.indoor(decimal("21"), BigDecimal.ZERO);
		var humid = ApparentTemperature.indoor(decimal("21"), decimal("50"));
		// Independent vapour-pressure reference at 21 C/50% RH: about 12.396 hPa = 1.2396 kPa.
		assertEquals(2.727, humid.celsius().subtract(dry.celsius()).doubleValue(), 0.003);
		var calm = ApparentTemperature.outdoorShade(decimal("21"), decimal("50"), BigDecimal.ZERO);
		var windy = ApparentTemperature.outdoorShade(decimal("21"), decimal("50"), decimal("5"));
		assertEquals(0, decimal("3.50").compareTo(calm.celsius().subtract(windy.celsius())));
		assertRounded("18.1", ApparentTemperature.indoor(decimal("21.125"), BigDecimal.ZERO));
		assertRounded("18.3", ApparentTemperature.indoor(decimal("21.358"), BigDecimal.ZERO));
		assertRounded("18.4", ApparentTemperature.indoor(decimal("21.36"), BigDecimal.ZERO));
		assertTrue(ApparentTemperature.indoor(decimal("21.125001"), BigDecimal.ZERO).celsius()
				.compareTo(ApparentTemperature.indoor(decimal("21.12"), BigDecimal.ZERO).celsius()) > 0);
	}

	@Test
	void testOneDecimalHalfEvenIncludingExactTiesAndNoNegativeZero() {
		assertRounded("10.2", ApparentTemperature.indoor(decimal("12.5"), BigDecimal.ZERO));
		assertRounded("11.4", ApparentTemperature.indoor(decimal("13.75"), BigDecimal.ZERO)); // 11.35 -> even 4.
		assertRounded("13.6", ApparentTemperature.indoor(decimal("16.25"), BigDecimal.ZERO)); // 13.65 -> even 6.
		assertEquals("20,7", ApparentTemperatureView.from(ApparentTemperature.indoor(decimal("21"), decimal("50"))).value());
		assertEquals("10,2", ApparentTemperatureView.from(ApparentTemperature.indoor(decimal("12.5"), BigDecimal.ZERO)).value());
		assertEquals("14,8", ApparentTemperatureView.from(ApparentTemperature.indoor(decimal("17.5"), BigDecimal.ZERO)).value());
		var zero = ApparentTemperatureView.from(new ApparentTemperature.Value(Model.OUTDOOR_SHADE, Status.AVAILABLE, decimal("-0.01")));
		assertEquals("0,0", zero.value());
	}

	@Test
	void testApprovedInclusiveProjectLimitsAndJustOutsideWithoutClamping() {
		for (String t : new String[]{"10", "35"}) {
			for (String rh : new String[]{"0", "100"}) {
				assertTrue(ApparentTemperature.indoor(decimal(t), decimal(rh)).available());
			}
		}
		for (String t : new String[]{"-10", "40"}) {
			for (String rh : new String[]{"0", "100"}) {
				for (String wind : new String[]{"0", "20"}) {
					assertTrue(ApparentTemperature.outdoorShade(decimal(t), decimal(rh), decimal(wind)).available());
				}
			}
		}
		for (String t : new String[]{"9.999999", "35.000001", "-237.7", "1E1000"}) {
			assertUnavailable(Status.OUTSIDE_DISPLAY_RANGE, ApparentTemperature.indoor(decimal(t), decimal("50")));
		}
		for (String t : new String[]{"-10.000001", "40.000001"}) {
			assertUnavailable(Status.OUTSIDE_DISPLAY_RANGE, ApparentTemperature.outdoorShade(decimal(t), decimal("50"), BigDecimal.ZERO));
		}
		assertUnavailable(Status.OUTSIDE_DISPLAY_RANGE, ApparentTemperature.outdoorShade(decimal("5"), decimal("50"), decimal("20.000001")));
	}

	@Test
	void testMissingUnusableAndOutsideRangeRemainDistinctWithoutInventedNumbers() {
		assertUnavailable(Status.MISSING_INPUT, ApparentTemperature.indoor(null, decimal("50")));
		assertUnavailable(Status.MISSING_INPUT, ApparentTemperature.indoor(decimal("21"), null));
		assertUnavailable(Status.MISSING_INPUT, ApparentTemperature.outdoorShade(decimal("5"), decimal("80"), null));
		for (String rh : new String[]{"-0.000001", "100.000001"}) {
			assertUnavailable(Status.UNUSABLE_INPUT, ApparentTemperature.indoor(decimal("21"), decimal(rh)));
		}
		assertUnavailable(Status.UNUSABLE_INPUT, ApparentTemperature.indoor(decimal("-273.15"), decimal("50")));
		assertUnavailable(Status.UNUSABLE_INPUT, ApparentTemperature.outdoorShade(decimal("5"), decimal("80"), decimal("-0.000001")));
		assertThrows(IllegalArgumentException.class, () -> new ApparentTemperature.Value(Model.INDOOR, Status.AVAILABLE, null));
		assertThrows(IllegalArgumentException.class, () -> new ApparentTemperature.Value(Model.INDOOR, Status.MISSING_INPUT, BigDecimal.ZERO));
		assertThrows(IllegalArgumentException.class, () -> ApparentTemperature.unavailable(Model.INDOOR, Status.AVAILABLE));
	}

	@Test
	void testFrameworkFreeDomainDoesNotDependOnIngestionWeatherOrPresentation() {
		var domain = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.dashboard.domain");
		classes().should().onlyDependOnClassesThat().resideInAnyPackage("java..", "nl.tufa.poc.bme680.dashboard.domain..").check(domain);
	}

	private void assertRounded(String expected, ApparentTemperature.Value indication) {
		assertEquals(Status.AVAILABLE, indication.status());
		assertEquals(expected, indication.celsius().setScale(1, RoundingMode.HALF_EVEN).toPlainString());
	}

	private void assertUnavailable(Status expected, ApparentTemperature.Value indication) {
		assertEquals(expected, indication.status());
		assertNull(indication.celsius());
		assertEquals("—", ApparentTemperatureView.from(indication).value());
		assertTrue(!ApparentTemperatureView.from(indication).available());
		assertTrue(!ApparentTemperatureView.from(indication).reason().isBlank());
	}

	private BigDecimal decimal(String value) { return new BigDecimal(value); }
}
