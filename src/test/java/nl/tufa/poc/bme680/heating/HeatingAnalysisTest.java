package nl.tufa.poc.bme680.heating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

import nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow;
import nl.tufa.poc.bme680.heating.domain.model.DegreeHourIndex;
import nl.tufa.poc.bme680.heating.domain.model.DegreeHourIndex.EnergyPeriod;
import nl.tufa.poc.bme680.heating.domain.model.DegreeHourIndex.PeriodMeaning;
import nl.tufa.poc.bme680.heating.domain.model.NetCooling;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureSeries;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureSeries.Point;

class HeatingAnalysisTest {
	private static final Instant START = Instant.parse("2027-01-01T00:00:00Z");

	@Test
	void testReferenceTwelveKwhOverSixtyDegreeHours() {
		var result = index(window(360), List.of(energy(0, 360, "12")), constant(360, "20"), constant(360, "10"));
		assertEquals(DegreeHourIndex.Status.AVAILABLE, result.status());
		number("60", result.degreeHours());
		number("12", result.kwh());
		number("0.2", result.kwhPerDegreeHour());
		assertEquals(Duration.ofHours(6), result.covered());
	}

	@Test
	void testUnconfirmedProviderMeaningBlocksAllNumbersEvenWithApparentlyCompleteInputs() {
		var result = DegreeHourIndex.calculate(window(360), PeriodMeaning.UNCONFIRMED,
				List.of(energy(0, 360, "12")), constant(360, "20"), constant(360, "10"));
		assertEquals(DegreeHourIndex.Status.PERIOD_MEANING_UNCONFIRMED, result.status());
		assertNull(result.kwh());
		assertNull(result.degreeHours());
		assertNull(result.kwhPerDegreeHour());
		assertEquals(0, result.matchedPeriods());
	}

	@Test
	void testIrregularTimeWeightingRatherThanArithmeticSnapshotAverage() {
		var indoor = new TemperatureSeries("indoor", List.of(point(0, "0"), point(20, "12"), point(40, "12"), point(60, "12")));
		var result = index(window(60), List.of(energy(0, 60, "1")), indoor, constant(60, "0"));
		number("10", result.degreeHours()); // Triangle over 20 minutes + 40 minutes at 12 K.
		number("0.1", result.kwhPerDegreeHour());
	}

	@Test
	void testIntegrationSplitsAtZeroCrossingInsteadOfClampingEndpointAverage() {
		var indoor = new TemperatureSeries("indoor", List.of(point(0, "-10"), point(20, "10"), point(40, "10"), point(60, "10")));
		var result = index(window(60), List.of(energy(0, 60, "1.5")), indoor, constant(60, "0"));
		number("7.5", result.degreeHours());
		number("0.2", result.kwhPerDegreeHour());
	}

	@Test
	void testAggregationDividesSumsNotAverageOfRatios() {
		var result = index(window(180), List.of(energy(0, 60, "1"), energy(60, 180, "9")),
				constant(180, "20"), constant(180, "10"));
		number("10", result.kwh());
		number("30", result.degreeHours());
		assertEquals(1.0 / 3, result.kwhPerDegreeHour().doubleValue(), 1e-15);
		assertEquals(2, result.matchedPeriods());
	}

	@Test
	void testSeparateTemperatureKnotsAndStoredPrecisionWithoutUiRounding() {
		var indoor = series(60, minute -> decimal("20").add(BigDecimal.valueOf(minute).divide(decimal("60"), MathContext.DECIMAL128)));
		var points = new ArrayList<Point>();
		for (int minute : new int[]{0, 5, 15, 25, 35, 45, 55, 60}) {
			points.add(new Point(START.plus(Duration.ofMinutes(minute)),
					decimal("10").add(BigDecimal.valueOf(minute).divide(decimal("60"), MathContext.DECIMAL128))));
		}
		var result = index(window(60), List.of(energy(0, 60, "1.234567890123456789")),
				indoor, new TemperatureSeries("knmi", points));
		number("10", result.degreeHours());
		number("0.1234567890123456789", result.kwhPerDegreeHour());
	}

	@Test
	void testNoProratingAtSelectionEdges() {
		var selected = new AnalysisWindow(START.plusSeconds(60), START.plus(Duration.ofHours(2)).minusSeconds(1));
		var result = index(selected, List.of(energy(0, 60, "1"), energy(60, 120, "1")),
				constant(120, "20"), constant(120, "10"));
		assertEquals(DegreeHourIndex.Status.NO_MATCHED_ENERGY, result.status());
		assertEquals(2, result.excludedEdges());
		assertNull(result.kwh());
		assertNull(result.kwhPerDegreeHour());
	}

	@Test
	void testMissingOrNegativeEnergyIsNotZeroButRealZeroIsValid() {
		var result = index(window(180), List.of(energy(0, 60, null), energy(60, 120, "-1"), energy(120, 180, "0")),
				constant(180, "20"), constant(180, "10"));
		assertEquals(DegreeHourIndex.Status.AVAILABLE, result.status());
		assertEquals(2, result.unusableEnergy());
		assertEquals(1, result.matchedPeriods());
		number("0", result.kwhPerDegreeHour());
		number("10", result.degreeHours());
		assertEquals(Duration.ofHours(1), result.covered());
	}

	@Test
	void testOneMissingTemperatureExcludesWholeEnergyPeriodAndItsLoad() {
		var indoor = series(120, minute -> minute == 30 ? null : decimal("20"));
		var result = index(window(120), List.of(energy(0, 60, "100"), energy(60, 120, "2")), indoor, constant(120, "10"));
		assertEquals(1, result.missingTemperature());
		number("2", result.kwh());
		number("10", result.degreeHours());
		number("0.2", result.kwhPerDegreeHour());
	}

	@Test
	void testLongInteriorGapIsNotCoveredDespiteExistingEndpoints() {
		var indoor = new TemperatureSeries("indoor", List.of(point(0, "20"), point(60, "20")));
		assertFalse(indoor.covers(START, START.plus(Duration.ofHours(1))));
		assertNull(indoor.at(START.plus(Duration.ofMinutes(30))));
		var result = index(window(60), List.of(energy(0, 60, "1")), indoor, constant(60, "10"));
		assertEquals(DegreeHourIndex.Status.NO_MATCHED_ENERGY, result.status());
		assertEquals(1, result.missingTemperature());
	}

	@Test
	void testNoHoldOrExtrapolationAndGapThresholdIsInclusive() {
		var indoor = new TemperatureSeries("indoor", List.of(point(0, "20"), point(20, "22")));
		number("21", indoor.at(START.plus(Duration.ofMinutes(10))));
		assertTrue(indoor.covers(START, START.plus(Duration.ofMinutes(20))));
		assertNull(indoor.at(START.minusNanos(1)));
		assertNull(indoor.at(START.plus(Duration.ofMinutes(20)).plusNanos(1)));
		var gap = new TemperatureSeries("indoor", List.of(point(0, "20"),
				new Point(START.plus(Duration.ofMinutes(20)).plusNanos(1), decimal("22"))));
		assertNull(gap.at(START.plus(Duration.ofMinutes(10))));
	}

	@Test
	void testMinimumLoadAndMeanDifferencePreventDivisionByTinyOrZeroLoad() {
		for (String outdoor : List.of("20", "21", "19.001")) {
			var result = index(window(60), List.of(energy(0, 60, "1")), constant(60, "20"), constant(60, outdoor));
			assertEquals(DegreeHourIndex.Status.INSUFFICIENT_LOAD, result.status());
			assertNull(result.kwhPerDegreeHour());
		}
		var boundary = index(window(60), List.of(energy(0, 60, "1")), constant(60, "20"), constant(60, "19"));
		assertEquals(DegreeHourIndex.Status.AVAILABLE, boundary.status());
		number("1", boundary.kwhPerDegreeHour());
		// D >= 1 alone is not sufficient when the average difference is below 1 K.
		var lowMean = index(window(180), List.of(energy(0, 180, "1")), constant(180, "20"), constant(180, "19.5"));
		number("1.5", lowMean.degreeHours());
		assertEquals(DegreeHourIndex.Status.INSUFFICIENT_LOAD, lowMean.status());
		var shortPeriod = index(window(10), List.of(energy(0, 10, "1")), constant(10, "20"), constant(10, "15"));
		assertEquals(DegreeHourIndex.Status.INSUFFICIENT_LOAD, shortPeriod.status());
		// Exact threshold after adding periods with recurring decimal-hour duration.
		var splitBoundary = index(window(60), List.of(energy(0, 20, "1"), energy(20, 40, "1"), energy(40, 60, "1")),
				constant(60, "20"), constant(60, "19"));
		assertEquals(DegreeHourIndex.Status.AVAILABLE, splitBoundary.status());
		number("1", splitBoundary.degreeHours());
	}

	@Test
	void testDuplicateRevisionsAndOverlappingOrUnorderedIntervalsMustBeResolvedBeforeArithmetic() {
		var indoor = constant(120, "20");
		var outdoor = constant(120, "10");
		assertThrows(IllegalArgumentException.class, () -> index(window(120),
				List.of(energy(0, 60, "1"), energy(0, 60, "2")), indoor, outdoor));
		assertThrows(IllegalArgumentException.class, () -> index(window(120),
				List.of(energy(60, 120, "1"), energy(0, 60, "2")), indoor, outdoor));
	}

	@Test
	void testReferenceCoolingAndOppositeWarmingSignWithoutClamping() {
		var cooling = series(120, minute -> decimal("21").subtract(BigDecimal.valueOf(minute).divide(decimal("120"), MathContext.DECIMAL128)));
		var rate = NetCooling.calculate(window(120), cooling).getFirst();
		assertEquals(NetCooling.Status.AVAILABLE, rate.status());
		assertEquals(0.5, rate.celsiusPerHour().doubleValue(), 1e-14);
		var warming = series(120, minute -> decimal("20").add(BigDecimal.valueOf(minute).divide(decimal("120"), MathContext.DECIMAL128)));
		assertEquals(-0.5, NetCooling.calculate(window(120), warming).getFirst().celsiusPerHour().doubleValue(), 1e-14);
		number("0", NetCooling.calculate(window(120), constant(120, "20")).getFirst().celsiusPerHour());
	}

	@Test
	void testFitUsesActualIrregularTimeCoordinatesAndNanoseconds() {
		var points = new ArrayList<Point>();
		// Unequal cadence, linear fall of 1 C/hour.
		for (int minute : new int[]{0, 5, 20, 40, 50, 70, 90, 110, 120}) {
			points.add(new Point(START.plus(Duration.ofMinutes(minute)).plusNanos(1),
					decimal("21").subtract(BigDecimal.valueOf(minute).divide(decimal("60"), MathContext.DECIMAL128))));
		}
		var rate = NetCooling.calculate(new AnalysisWindow(START.plusNanos(1),
				START.plus(Duration.ofHours(2)).plusNanos(1)), new TemperatureSeries("indoor", points)).getFirst();
		assertEquals(NetCooling.Status.AVAILABLE, rate.status());
		assertEquals(1, rate.celsiusPerHour().doubleValue(), 1e-14);
	}

	@Test
	void testFitRefusesMissingPointsLongGapsAndInsufficientTimeSpan() {
		assertEquals(NetCooling.Status.GAP, NetCooling.calculate(window(120),
				series(120, minute -> minute == 60 ? null : decimal("20"))).getFirst().status());
		assertEquals(NetCooling.Status.INSUFFICIENT_POINTS, NetCooling.calculate(window(120),
				new TemperatureSeries("indoor", List.of(point(0, "21"), point(120, "20")))).getFirst().status());
		assertEquals(NetCooling.Status.INSUFFICIENT_SPAN, NetCooling.calculate(window(120), constant(60, "20")).getFirst().status());
		assertEquals(NetCooling.Status.GAP, NetCooling.calculate(window(120),
				new TemperatureSeries("indoor", List.of(point(0, "21"), point(60, "20"), point(120, "19")))).getFirst().status());
	}

	@Test
	void testSeparateFixedWindowsNeverFitAcrossMissingPeriod() {
		var points = new ArrayList<>(constant(120, "20").points());
		points.addAll(series(120, minute -> decimal("19")).points().stream()
				.map(point -> new Point(point.at().plus(Duration.ofHours(4)), point.celsius())).toList());
		var rates = NetCooling.calculate(window(360), new TemperatureSeries("indoor", points));
		assertEquals(3, rates.size());
		assertEquals(NetCooling.Status.AVAILABLE, rates.get(0).status());
		assertNull(rates.get(1).celsiusPerHour());
		assertEquals(NetCooling.Status.AVAILABLE, rates.get(2).status());
	}

	@Test
	void testTimeWindowUsesElapsedDurationAcrossBothDstTransitions() {
		for (String local : List.of("2026-03-29T00:00:00+01:00[Europe/Amsterdam]", "2026-10-25T00:00:00+02:00[Europe/Amsterdam]")) {
			var start = ZonedDateTime.parse(local);
			long hours = Duration.between(start.toInstant(), start.plusDays(1).toInstant()).toHours();
			assertTrue(hours == 23 || hours == 25);
			var selected = new AnalysisWindow(start.toInstant(), start.plusDays(1).toInstant());
			var rates = NetCooling.calculate(selected, new TemperatureSeries("indoor", List.of()));
			assertEquals((hours + 1) / 2, rates.size());
			assertEquals(selected.from(), rates.getFirst().from());
			assertEquals(selected.to(), rates.getLast().to());
		}
	}

	@Test
	void testHardWindowRowAndDecimalBoundsAndUniqueSampleTimes() {
		assertThrows(IllegalArgumentException.class, () -> new AnalysisWindow(START, START));
		assertThrows(IllegalArgumentException.class, () -> new AnalysisWindow(START, START.plus(Duration.ofDays(31)).plusNanos(1)));
		var max = new AnalysisWindow(START, START.plus(Duration.ofDays(31)));
		assertEquals(372, NetCooling.calculate(max, new TemperatureSeries("indoor", List.of())).size());
		assertThrows(IllegalArgumentException.class, () -> new TemperatureSeries("indoor", List.of(point(0, "20"), point(0, "21"))));
		assertThrows(IllegalArgumentException.class, () -> new Point(START, decimal("1e1001")));
		assertThrows(IllegalArgumentException.class, () -> new TemperatureSeries("indoor",
				java.util.Collections.nCopies(TemperatureSeries.MAX_POINTS + 1, point(0, "20"))));
		assertThrows(IllegalArgumentException.class, () -> index(window(60),
				java.util.Collections.nCopies(DegreeHourIndex.MAX_ENERGY_PERIODS + 1, energy(0, 60, "1")),
				constant(60, "20"), constant(60, "10")));
	}

	@Test
	void testAnalysisDomainDependsOnlyOnJava() {
		var domain = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.heating.domain");
		classes().should().onlyDependOnClassesThat().resideInAnyPackage("java..", "nl.tufa.poc.bme680.heating.domain..").check(domain);
	}

	@Test
	void testOwnerConfirmedAmsterdamHourlyStartsAcrossTwentyThreeAndTwentyFiveHourDays() {
		for (String local : List.of("2026-03-29T00:00:00+01:00[Europe/Amsterdam]", "2026-10-25T00:00:00+02:00[Europe/Amsterdam]")) {
			var start = ZonedDateTime.parse(local);
			var end = start.plusDays(1);
			int hours = (int) Duration.between(start.toInstant(), end.toInstant()).toHours();
			var periods = new ArrayList<EnergyPeriod>();
			var inside = new ArrayList<Point>();
			var outside = new ArrayList<Point>();
			for (int hour = 0; hour < hours; hour++) {
				var at = start.plusHours(hour).toInstant();
				assertEquals(at.plusSeconds(3600), nl.tufa.poc.bme680.heating.domain.model.HeatingEnergy.hourlyEnd(at));
				periods.add(new EnergyPeriod(at, nl.tufa.poc.bme680.heating.domain.model.HeatingEnergy.hourlyEnd(at), BigDecimal.ONE));
			}
			for (int minute = 0; minute <= hours * 60; minute += 10) {
				var at = start.toInstant().plusSeconds(minute * 60L);
				inside.add(new Point(at, decimal("20")));
				outside.add(new Point(at, decimal("10")));
			}
			var result = nl.tufa.poc.bme680.heating.domain.model.HeatingEnergy.calculate(
					new AnalysisWindow(start.toInstant(), end.toInstant()), periods,
					new TemperatureSeries("room", inside), new TemperatureSeries("knmi", outside));
			assertEquals(hours, result.total().matchedPeriods());
			number(Integer.toString(hours), result.total().kwh());
			number(Integer.toString(hours * 10), result.total().degreeHours());
			number("0.1", result.total().kwhPerDegreeHour());
		}
		assertThrows(IllegalArgumentException.class,
				() -> nl.tufa.poc.bme680.heating.domain.model.HeatingEnergy.hourlyEnd(START.plusSeconds(1)));
	}

	@Test
	void testReadApplicationHasNoFrameworkProviderOrInfrastructureDependency() {
		var application = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("nl.tufa.poc.bme680.heating.application");
		classes().should().onlyDependOnClassesThat().resideInAnyPackage("java..", "lombok..",
				"nl.tufa.poc.bme680.heating.application..", "nl.tufa.poc.bme680.heating.domain..").check(application);
	}

	private static DegreeHourIndex.Result index(AnalysisWindow window, List<EnergyPeriod> periods,
			TemperatureSeries indoor, TemperatureSeries outdoor) {
		return DegreeHourIndex.calculate(window, PeriodMeaning.CONFIRMED_INTERVAL_ENERGY_KWH, periods, indoor, outdoor);
	}

	private static AnalysisWindow window(int minutes) {
		return new AnalysisWindow(START, START.plus(Duration.ofMinutes(minutes)));
	}

	private static EnergyPeriod energy(int from, int to, String kwh) {
		return new EnergyPeriod(START.plus(Duration.ofMinutes(from)), START.plus(Duration.ofMinutes(to)), kwh == null ? null : decimal(kwh));
	}

	private static Point point(int minute, String celsius) {
		return new Point(START.plus(Duration.ofMinutes(minute)), celsius == null ? null : decimal(celsius));
	}

	private static TemperatureSeries constant(int minutes, String celsius) {
		return series(minutes, minute -> decimal(celsius));
	}

	private static TemperatureSeries series(int minutes, IntFunction<BigDecimal> values) {
		var points = new ArrayList<Point>();
		for (int minute = 0; minute <= minutes; minute += 10) {
			points.add(new Point(START.plus(Duration.ofMinutes(minute)), values.apply(minute)));
		}
		return new TemperatureSeries("indoor", points);
	}

	private static BigDecimal decimal(String value) {
		return new BigDecimal(value);
	}

	private static void number(String expected, BigDecimal actual) {
		assertTrue(decimal(expected).subtract(actual).abs().compareTo(decimal("1e-28")) <= 0,
				() -> "Expected " + expected + ", got " + actual);
	}
}
