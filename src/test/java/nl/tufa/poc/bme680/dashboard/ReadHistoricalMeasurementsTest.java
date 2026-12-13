package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.application.ReadHistoricalMeasurements;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;

class ReadHistoricalMeasurementsTest {
	private final ReadMeasurements reads = mock(ReadMeasurements.class);
	private final Clock clock = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC);
	private final Duration gap = Duration.ofMinutes(5);

	@Test
	void testHistoryReadsOnlyChartSeriesWithoutFetchingAnUnusedRawTable() {
		var series = mock(MeasurementSeries.class);
		when(reads.series(any(), eq(gap))).thenReturn(series);
		var page = new ReadHistoricalMeasurements(reads, clock, gap).load("room", Map.of("range", "1h"), false);
		assertSame(series, page.series());
		verify(reads).series(page.selection().window(), gap);
		verifyNoMoreInteractions(reads);
	}

	@Test
	void testPeriodsKeepTheUserSelectedAggregationLevel() {
		var series = mock(MeasurementSeries.class);
		when(reads.periods(any(), eq(MeasurementBucketPeriod.HOUR), eq(gap))).thenReturn(series);
		var page = new ReadHistoricalMeasurements(reads, clock, gap)
				.load("room", Map.of("range", "1h", "period", "hour"), true);
		assertSame(series, page.series());
		verify(reads).periods(page.selection().window(), MeasurementBucketPeriod.HOUR, gap);
		verifyNoMoreInteractions(reads);
	}
}
