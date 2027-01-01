package nl.tufa.poc.bme680.heating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis;
import nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow;
import nl.tufa.poc.bme680.heating.domain.model.DegreeHourIndex;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureOverview;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureSeries;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureSeries.Point;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Source;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Status;
import nl.tufa.poc.bme680.heating.infrastructure.web.HeatingFilters;
import nl.tufa.poc.bme680.heating.infrastructure.web.HeatingResponseBudget;
import nl.tufa.poc.bme680.heating.infrastructure.web.HeatingView;
import nl.tufa.poc.bme680.heating.infrastructure.web.HeatingTimes;
import nl.tufa.poc.bme680.security.BrowserNavigation;

class HeatingReadTest {
	private static final Instant START = Instant.parse("2027-01-01T00:00:00Z");
	private static final AnalysisWindow WINDOW = new AnalysisWindow(START, START.plus(Duration.ofHours(2)));
	private static final String ZONE = "a".repeat(64);

	@Test
	void testNoAutomaticZoneSelectionAndIndependentOutdoorDespiteRoomStorageFailure() {
		var repository = mock(HeatingReadRepository.class);
		when(repository.defaultSource()).thenReturn("generation-a");
		when(repository.catalog()).thenReturn(new HeatingReadRepository.Catalog("generation-a", List.of(), Status.EMPTY));
		when(repository.room("generation-a", null, WINDOW)).thenReturn(
				new HeatingReadRepository.Room(Source.unavailable(Status.STORAGE), List.of(), 0));
		when(repository.outdoor(WINDOW)).thenReturn(new Source(Status.AVAILABLE, List.of(new Point(START, BigDecimal.TEN))));
		var report = new ReadHeatingAnalysis(repository).read(WINDOW, null, null, null);
		assertEquals(Status.STORAGE, report.room().status());
		assertEquals(1, report.outdoor().overview().usablePoints());
		assertTrue(report.cooling().stream().allMatch(rate -> rate.celsiusPerHour() == null));
		assertEquals(DegreeHourIndex.Status.NO_MATCHED_ENERGY, report.energyStatus());
	}

	@Test
	void testExactGenerationZoneAndOptionalSensorRemainSeparateAndSameTimeAxis() {
		var repository = mock(HeatingReadRepository.class);
		when(repository.catalog()).thenReturn(new HeatingReadRepository.Catalog("generation-a",
				List.of(new HeatingReadRepository.Choice("other-room", "Hal")), Status.AVAILABLE));
		var indoor = new Source(Status.AVAILABLE, List.of(new Point(START, new BigDecimal("21.12505"))));
		when(repository.room("old-generation", ZONE, WINDOW)).thenReturn(new HeatingReadRepository.Room(indoor,
				List.of(new HeatingReadRepository.Choice(ZONE, "Apparaat · Zone")), 1));
		when(repository.outdoor(WINDOW)).thenReturn(Source.unavailable(Status.EMPTY));
		when(repository.sensor("other-room", WINDOW)).thenReturn(new Source(Status.AVAILABLE, List.of(new Point(START, BigDecimal.TEN))));
		var report = new ReadHeatingAnalysis(repository).read(WINDOW, "old-generation", ZONE, "other-room");
		assertEquals("old-generation", report.source());
		assertEquals(new BigDecimal("21.12505"), report.room().overview().buckets().getFirst().minimum());
		assertEquals(BigDecimal.TEN, report.extra().overview().buckets().getFirst().minimum());
		verify(repository).room("old-generation", ZONE, WINDOW);
		var view = HeatingView.from(report);
		assertEquals("21,1", view.temperatures().getFirst().rows().getFirst().values().getFirst());
		for (var panel : view.temperatures()) {
			assertEquals(WINDOW.from().toString(), panel.from());
			assertEquals(WINDOW.to().toString(), panel.to());
			assertEquals(view.temperatures().getFirst().axis(), panel.axis());
		}
	}

	@Test
	void testNoReadsForInvalidSelection() {
		var repository = mock(HeatingReadRepository.class);
		org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
				() -> new ReadHeatingAnalysis(repository).read(WINDOW, null, "wrong", null));
		verifyNoInteractions(repository);
	}

	@Test
	void testBoundedProjectionUsesEveryPointPreservesExtremaAndInternalMissingValue() {
		var points = new ArrayList<Point>();
		for (int i = 0; i <= 3600; i++) {
			points.add(new Point(START.plusSeconds(i), i == 1500 ? null : BigDecimal.valueOf(i == 1499 ? 100 : 20)));
		}
		var overview = TemperatureOverview.from(new AnalysisWindow(START, START.plusSeconds(3600)), new TemperatureSeries("fixture", points));
		assertTrue(overview.buckets().size() <= 300);
		assertEquals(3601, overview.sourcePoints());
		assertEquals(3600, overview.usablePoints());
		assertEquals(3601, overview.buckets().stream().mapToInt(b -> b.usable() + b.missing()).sum());
		assertEquals(new BigDecimal("100"), overview.buckets().stream().map(TemperatureOverview.Bucket::maximum)
				.filter(java.util.Objects::nonNull).max(BigDecimal::compareTo).orElseThrow());
		assertTrue(overview.buckets().stream().anyMatch(TemperatureOverview.Bucket::gapWithin));
		assertEquals(START.plusSeconds(3600), overview.last());
	}

	@Test
	void testFiltersRecoverErrorsPreserveValuesAndUseRealElapsedPresetTime() {
		var valid = HeatingFilters.parse(Map.of("from", new String[]{"2026-03-29T00:00:00+01:00"},
				"to", new String[]{"2026-03-30T00:00:00+02:00"}), START);
		assertTrue(valid.valid());
		assertEquals(Duration.ofHours(23), Duration.between(valid.window().from(), valid.window().to()));
		var preset = HeatingFilters.parse(Map.of("preset", new String[]{"31d"}), START);
		assertEquals(Duration.ofDays(31), Duration.between(preset.window().from(), preset.window().to()));
		var invalid = HeatingFilters.parse(Map.of("selection", new String[]{ZONE},
				"from", new String[]{"bad"}, "sensor", new String[]{"one", "two"}), START);
		assertFalse(invalid.valid());
		assertEquals(ZONE, invalid.selection());
		assertEquals("bad", invalid.from());
	}

	@Test
	void testLocalDateFieldsRejectNonexistentTimeAndRequireExplicitRepeatedHour() {
		var spring = HeatingFilters.parse(Map.of("from", new String[]{"2026-03-29T02:30"},
				"to", new String[]{"2026-03-29T04:30"}), START);
		assertFalse(spring.valid());
		assertTrue(spring.errors().get("from").contains("bestaat niet"));
		var autumn = HeatingFilters.parse(Map.of("from", new String[]{"2026-10-25T02:30"},
				"to", new String[]{"2026-10-25T03:30"}), START);
		assertFalse(autumn.valid());
		assertTrue(autumn.fromAmbiguous());
		assertTrue(autumn.errors().get("from").contains("twee keer"));
		var repeated = HeatingFilters.parse(Map.of("from", new String[]{"2026-10-25T02:30"},
				"fromOffset", new String[]{"+02:00"}, "to", new String[]{"2026-10-25T02:30"},
				"toOffset", new String[]{"+01:00"}), START);
		assertTrue(repeated.valid());
		assertEquals(Duration.ofHours(1), Duration.between(repeated.window().from(), repeated.window().to()));
		assertTrue(HeatingTimes.display(repeated.window().from()).contains("zomertijd"));
		assertTrue(HeatingTimes.display(repeated.window().to()).contains("wintertijd"));
	}

	@Test
	void testExistingExactBookmarksRetainNanosecondsAndUseLocalFields() {
		var form = HeatingFilters.parse(Map.of("from", new String[]{"2027-01-01T00:00:00.123456789Z"},
				"to", new String[]{"2027-01-01T02:00:00Z"}), START);
		assertTrue(form.valid());
		assertEquals(123456789, form.window().from().getNano());
		assertEquals("2027-01-01T01:00:00.123456789", form.from());
		assertEquals("text", form.fromType());
		assertEquals("datetime-local", form.toType());
	}

	@Test
	void testResultsExposeCoveredHoursAndNeverRoundTinyConsumptionToRealZero() {
		var repository = mock(HeatingReadRepository.class);
		when(repository.catalog()).thenReturn(new HeatingReadRepository.Catalog("generation-a", List.of(), Status.EMPTY));
		var indoor = new ArrayList<Point>();
		var outdoor = new ArrayList<Point>();
		for (int minute = 0; minute <= 60; minute += 10) {
			indoor.add(new Point(START.plusSeconds(minute * 60L), new BigDecimal("20")));
			outdoor.add(new Point(START.plusSeconds(minute * 60L), BigDecimal.TEN));
		}
		var choices = List.of(new HeatingReadRepository.Choice(ZONE, "Woonkamer"));
		when(repository.outdoor(WINDOW)).thenReturn(new Source(Status.AVAILABLE, outdoor));
		when(repository.room("generation-a", ZONE, WINDOW)).thenReturn(new HeatingReadRepository.Room(
				new Source(Status.AVAILABLE, indoor), choices, 7,
				new HeatingReadRepository.Energy(Status.AVAILABLE, List.of(new DegreeHourIndex.EnergyPeriod(
						START, START.plusSeconds(3600), new BigDecimal("0.000001"))), 0)));
		var view = HeatingView.from(new ReadHeatingAnalysis(repository).read(WINDOW, "generation-a", ZONE, null));
		assertEquals("<0,01", view.consumption().value());
		assertEquals("<0,001", view.index().value());
		assertEquals("1 van 2 uur gebruikt", view.coverage());
		assertEquals(1, view.energyPanels().getFirst().columns().size());
		assertEquals(1, view.energyPanels().getFirst().rows().getFirst().values().size());
		assertTrue(view.cooling().zeroY() != null);
		when(repository.room("generation-a", ZONE, WINDOW)).thenReturn(new HeatingReadRepository.Room(
				new Source(Status.AVAILABLE, indoor), choices, 7,
				new HeatingReadRepository.Energy(Status.AVAILABLE, List.of(new DegreeHourIndex.EnergyPeriod(
						START, START.plusSeconds(3600), BigDecimal.ZERO)), 0)));
		assertEquals("0,00", HeatingView.from(new ReadHeatingAnalysis(repository).read(WINDOW, "generation-a", ZONE, null)).consumption().value());
	}

	@Test
	void testCoolingPresentationPreservesDirectionAndExplicitZeroLine() {
		var repository = mock(HeatingReadRepository.class);
		when(repository.catalog()).thenReturn(new HeatingReadRepository.Catalog("generation-a", List.of(), Status.EMPTY));
		when(repository.outdoor(WINDOW)).thenReturn(Source.unavailable(Status.EMPTY));
		for (int direction : new int[]{-1, 1}) {
			var points = new ArrayList<Point>();
			for (int minute = 0; minute <= 120; minute += 10) {
				var change = BigDecimal.valueOf(direction * minute).divide(BigDecimal.valueOf(120), java.math.MathContext.DECIMAL128);
				points.add(new Point(START.plusSeconds(minute * 60L), new BigDecimal("21").add(change)));
			}
			when(repository.room("generation-a", ZONE, WINDOW)).thenReturn(new HeatingReadRepository.Room(
					new Source(Status.AVAILABLE, points), List.of(new HeatingReadRepository.Choice(ZONE, "Woonkamer")), points.size()));
			var panel = HeatingView.from(new ReadHeatingAnalysis(repository).read(WINDOW, "generation-a", ZONE, null)).cooling();
			assertTrue(panel.rows().getFirst().values().getFirst().startsWith(direction < 0 ? "+0,5" : "−0,5"));
			double zero = Double.parseDouble(panel.zeroY());
			double dot = Double.parseDouble(panel.dots().getFirst().y());
			assertTrue(direction < 0 ? dot < zero : dot > zero);
		}
	}

	@Test
	void testSparseBucketEdgesCannotLookContinuouslyCovered() {
		var points = new ArrayList<Point>();
		for (int i = 0; i <= 300; i++) points.add(new Point(START.plusSeconds(i), BigDecimal.TEN));
		points.add(new Point(START.plus(Duration.ofDays(31)), BigDecimal.TEN));
		var window = new AnalysisWindow(START, START.plus(Duration.ofDays(31)));
		var overview = TemperatureOverview.from(window, new TemperatureSeries("fixture", points));
		assertEquals(2, overview.buckets().size());
		assertTrue(overview.buckets().stream().allMatch(TemperatureOverview.Bucket::gapWithin));
		assertEquals(Duration.ofSeconds(300), overview.supported());
	}

	@Test
	void testSafeReturnRetainsOnlyBoundedReadFilters() {
		String target = "/dashboard/heating?source=generation-a&selection=" + ZONE + "&sensor=living-room&from=2027-01-01T00:00:00Z";
		assertEquals(target, BrowserNavigation.safeTarget(target));
		assertEquals("", BrowserNavigation.safeTarget(target + "&unknown=value"));
	}

	@Test
	void testResponseBudgetNeverPublishesPartialHtml() throws Exception {
		var request = new MockHttpServletRequest("GET", "/dashboard/heating");
		var response = new MockHttpServletResponse();
		new HeatingResponseBudget().doFilter(request, response, (req, res) -> {
			res.setContentType("text/html;charset=UTF-8");
			res.getWriter().write("X".repeat(HeatingResponseBudget.MAX_BYTES + 1));
		});
		assertEquals(422, response.getStatus());
		assertTrue(response.getContentAsString().contains("geen gedeeltelijke"));
		assertFalse(response.getContentAsString().contains("XXXXX"));
		assertTrue(response.getContentAsByteArray().length < 1024);
	}
}
