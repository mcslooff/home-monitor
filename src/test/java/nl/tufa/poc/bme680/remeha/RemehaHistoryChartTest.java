package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingMetric;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotOverview;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaReadingView;

class RemehaHistoryChartTest {
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");

	@Test
	void testOverviewPreservesAnOlderSpikeOutsideTheDetailPageAndShowsDistinctCoverage() {
		var detail = List.of(sample(60, "1"), sample(120, "1"));
		var all = List.of(detail.getFirst(), detail.getLast(), sample(600, "99"), sample(1200, "0"));
		var view = view(detail, all, RemehaSnapshotOverview.Status.COMPLETE);
		assertEquals(2, view.chart().points().size());
		assertEquals(4, view.overview().chart().points().size());
		assertEquals("99", view.overview().chart().maximum());
		assertEquals(4, view.overview().rows().size());
		assertFalse(view.coverage().shownFrom().equals(view.overview().coverage().shownFrom()));
		assertEquals(view.coverage().selectedFrom(), view.overview().coverage().selectedFrom());
		assertEquals(3, view.overview().chart().timeTicks().size());
		assertTrue(view.overview().chart().timeTicks().getFirst().label().contains("+01:00"));
		assertEquals(3, view.overview().chart().valueTicks().size());
	}

	@Test
	void testConstantAndSinglePointSeriesHaveARealScaleAndFiniteCoordinates() {
		for (var samples : List.of(List.of(sample(60, "1.8")), List.of(sample(60, "0"), sample(120, "0")))) {
			var chart = view(samples, samples, RemehaSnapshotOverview.Status.COMPLETE).chart();
			assertFalse(chart.valueTicks().getFirst().label().equals(chart.valueTicks().getLast().label()));
			assertTrue(chart.points().stream().allMatch(p -> Double.isFinite(Double.parseDouble(p.x()))
					&& Double.isFinite(Double.parseDouble(p.y()))));
		}
		var single = view(List.of(sample(60, "1.8")), List.of(sample(60, "1.8")), RemehaSnapshotOverview.Status.COMPLETE);
		assertEquals("435.00", single.chart().points().getFirst().x());
		assertEquals(1, single.chart().timeTicks().size());
	}

	@Test
	void testNullMissingApplianceAndLongUnobservedIntervalsBreakLinesWithoutZeroFill() {
		var missing = RemehaSnapshotFixtures.json("{\"appliances\":[]}", NOW.minusSeconds(240));
		var samples = List.of(sample(60, "2"), sample(120, "null"), sample(180, "1"), missing,
				sample(300, "3"), sample(7200, "4"));
		var view = view(samples, samples, RemehaSnapshotOverview.Status.COMPLETE);
		assertEquals(4, view.overview().chart().points().size());
		assertEquals(4, view.overview().chart().segments().size());
		assertEquals("Geen waarde (null)", view.overview().rows().get(1).value());
		assertEquals("Niet aangeleverd", view.overview().rows().get(3).value());
		assertEquals(6, view.overview().coverage().count());
		assertEquals(4, view.overview().coverage().numericCount());
	}

	@Test
	void testUnavailableOverviewNeverMasqueradesAsAnEmptyOrSampledFullPeriod() {
		for (var reason : List.of(RemehaSnapshotOverview.Status.ROW_LIMIT, RemehaSnapshotOverview.Status.BYTE_LIMIT)) {
			var view = view(List.of(sample(60, "1")), List.of(), reason);
			assertFalse(view.overview().complete());
			assertTrue(view.overview().chart().points().isEmpty());
			assertEquals(1, view.chart().points().size());
			assertTrue(view.overview().explanation().contains(reason == RemehaSnapshotOverview.Status.ROW_LIMIT ? "1536" : "8 MiB"));
		}
	}

	@Test
	void testEmptyAndEntirelyMissingSeriesDoNotInventAxesOrValues() {
		var empty = view(List.of(), List.of(), RemehaSnapshotOverview.Status.COMPLETE);
		assertTrue(empty.overview().complete());
		assertEquals(0, empty.overview().coverage().count());
		assertTrue(empty.overview().chart().points().isEmpty());
		var missing = view(List.of(sample(60, "null")), List.of(sample(60, "null")), RemehaSnapshotOverview.Status.COMPLETE);
		assertTrue(missing.overview().chart().valueTicks().isEmpty());
		assertEquals(0, missing.overview().coverage().numericCount());
	}

	private RemehaReadingView.History view(List<RemehaSnapshot> detail, List<RemehaSnapshot> all, RemehaSnapshotOverview.Status status) {
		var state = new RemehaCollectionStore.Status("fixture-source", RemehaCollectionStore.Outcome.SUCCESS, NOW, NOW, NOW, null, 0);
		var current = new ReadRemeha.Current(state, null, NOW, Duration.ofMinutes(30), true);
		return RemehaReadingView.history(new ReadRemeha.History(current, RemehaReadingKey.of("fixture"),
				RemehaReadingMetric.WATER_PRESSURE, null, NOW.minusSeconds(86400), NOW,
				new RemehaSnapshotPage(detail, null), new RemehaSnapshotOverview(status, all)));
	}

	private RemehaSnapshot sample(long seconds, String pressure) {
		return RemehaSnapshotFixtures.json("{\"appliances\":[{\"applianceId\":\"fixture\",\"waterPressure\":" + pressure + "}]}",
				NOW.minusSeconds(seconds));
	}
}
