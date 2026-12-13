package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryChart;
import nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryMetric;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucket;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementMetric;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.SampleStatistics;

class HistoryChartTest {
	private final Instant start = Instant.parse("2026-12-01T00:00:00Z");
	private final MeasurementWindow window = new MeasurementWindow("room", start, start.plusSeconds(14400));
	private final HistoryMetric metric = HistoryMetric.of(MeasurementMetric.TEMPERATURE);

	@Test
	void testRawLineBreaksAtGapsButNotAtEqualThresholdAndPreservesAllPoints() {
		var rows = List.of(row(0, "20"), row(300, "21"), row(601, "99"), row(602, "22"));
		var chart = HistoryChart.from(new MeasurementSeries(window, MeasurementBucketPeriod.RAW,
				Duration.ofMinutes(5), rows, List.of()), metric);
		assertEquals(4, chart.points().size());
		assertEquals(2, chart.lines().size());
		assertTrue(chart.summary().contains("99.000000"));
	}

	@Test
	void testAggregatesRetainMinMaxAndIsolateInternalGapsAndEmptyBuckets() {
		var spans = MeasurementBucketPeriod.HOUR.spans(window);
		var first = new SampleStatistics(2, new BigDecimal("10"), new BigDecimal("90"), new BigDecimal("100"));
		var last = new SampleStatistics(1, new BigDecimal("20"), new BigDecimal("20"), new BigDecimal("20"));
		var buckets = List.of(
				bucket(spans.get(0), first, true, false), bucket(spans.get(1), last, false, false),
				bucket(spans.get(2), SampleStatistics.empty(), false, true), bucket(spans.get(3), last, false, true));
		var chart = HistoryChart.from(new MeasurementSeries(window, MeasurementBucketPeriod.HOUR,
				Duration.ofMinutes(5), List.of(), buckets), metric);
		assertEquals(3, chart.points().size());
		assertEquals(3, chart.ranges().size());
		assertTrue(chart.lines().isEmpty());
		assertTrue(chart.summary().contains("35.000000")); // (100 + 20 + 20) / 4, not mean of bucket means.
		assertTrue(chart.summary().contains("90.000000"));
		assertFalse(chart.ranges().getFirst().top().equals(chart.ranges().getFirst().bottom()));
	}

	@Test
	void testEmptyIsNotZeroAndConstantExtremeValuesHaveFiniteCoordinates() {
		var empty = HistoryChart.from(new MeasurementSeries(window, MeasurementBucketPeriod.RAW,
				Duration.ofMinutes(5), List.of(), List.of()), metric);
		assertTrue(empty.empty());
		assertTrue(empty.points().isEmpty());
		assertTrue(empty.minimum().isEmpty());
		var chart = HistoryChart.from(new MeasurementSeries(window, MeasurementBucketPeriod.RAW,
				Duration.ofMinutes(5), List.of(row(0, "99999999999999.999999")), List.of()), metric);
		assertFalse(chart.empty());
		assertTrue(Double.isFinite(Double.parseDouble(chart.points().getFirst().y())));
		assertEquals("130.000", chart.points().getFirst().x());
		assertThrows(IllegalArgumentException.class, () -> HistoryChart.from(new MeasurementSeries(window,
				MeasurementBucketPeriod.RAW, Duration.ofMinutes(5), java.util.Collections.nCopies(601, row(0, "20")), List.of()), metric));
	}

	private MeasurementBucket bucket(nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketSpan span,
			SampleStatistics stats, boolean within, boolean before) {
		return new MeasurementBucket(span, stats.count(), Map.of(MeasurementMetric.TEMPERATURE, stats),
				stats.count() == 0 ? null : span.from(), stats.count() == 0 ? null : span.to().minusSeconds(1), within, before);
	}

	private Measurement row(int seconds, String value) {
		return new Measurement("room", "Room", start.plusSeconds(seconds), start.plusSeconds(seconds),
				new BigDecimal(value), BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE);
	}
}
