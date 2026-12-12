package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketLimitException;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.SampleStatistics;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;

class MeasurementBucketsTest {
	@Test
	void testCalendarDaysAndRepeatedHoursRespectDstWithoutDatabaseTimezoneRules() {
		var spring = window("2026-03-28T23:00:00Z", "2026-03-29T22:00:00Z");
		var fall = window("2026-10-24T22:00:00Z", "2026-10-25T23:00:00Z");
		assertEquals(23, Duration.between(MeasurementBucketPeriod.DAY.spans(spring).getFirst().from(),
				MeasurementBucketPeriod.DAY.spans(spring).getFirst().to()).toHours());
		assertEquals(25, Duration.between(MeasurementBucketPeriod.DAY.spans(fall).getFirst().from(),
				MeasurementBucketPeriod.DAY.spans(fall).getFirst().to()).toHours());
		var repeated = MeasurementBucketPeriod.HOUR.spans(window("2026-10-25T00:00:00Z", "2026-10-25T02:00:00Z"));
		assertEquals(2, repeated.size());
		assertEquals(2, repeated.get(0).start().atZone(MeasurementBucketPeriod.DISPLAY_ZONE).getHour());
		assertEquals(2, repeated.get(1).start().atZone(MeasurementBucketPeriod.DISPLAY_ZONE).getHour());
		assertFalse(repeated.get(0).key() == repeated.get(1).key());
		assertFalse(MeasurementBucketPeriod.DAY.spans(fall).getFirst().partial());
	}

	@Test
	void testIsoWeekQuarterLeapYearAndPartialEdgesHaveExplicitNaturalBoundaries() {
		var week = MeasurementBucketPeriod.WEEK.spans(window("2025-01-01T00:00:00Z", "2025-01-02T00:00:00Z")).getFirst();
		assertEquals(Instant.parse("2024-12-29T23:00:00Z"), week.start());
		assertTrue(week.partial());
		var quarters = MeasurementBucketPeriod.QUARTER.spans(window("2024-12-31T23:00:00Z", "2025-12-31T23:00:00Z"));
		assertEquals(4, quarters.size());
		assertEquals(Instant.parse("2025-03-31T22:00:00Z"), quarters.getFirst().end());
		var leap = MeasurementBucketPeriod.YEAR.spans(window("2023-12-31T23:00:00Z", "2024-12-31T23:00:00Z"));
		assertEquals(1, leap.size());
		assertEquals(366, Duration.between(leap.getFirst().start(), leap.getFirst().end()).toDays());
		assertFalse(leap.getFirst().partial());
	}

	@Test
	void testPointLimitIncludesPartialBucketsAndInvalidSelectionsDoNotReachRepository() {
		var start = Instant.parse("2025-01-01T00:00:00Z");
		var exact = new MeasurementWindow("room", start, start.plusSeconds(600 * 60));
		assertEquals(600, MeasurementBucketPeriod.MINUTE.spans(exact).size());
		var over = new MeasurementWindow("room", start.plusNanos(1), exact.to().plusNanos(1));
		assertThrows(MeasurementBucketLimitException.class, () -> MeasurementBucketPeriod.MINUTE.spans(over));
		assertEquals(MeasurementBucketPeriod.FIVE_MINUTES, MeasurementBucketPeriod.automatic(over));
		var repository = mock(MeasurementReadRepository.class);
		var reads = new ReadMeasurements(repository);
		assertThrows(MeasurementBucketLimitException.class,
				() -> reads.periods(over, MeasurementBucketPeriod.MINUTE, Duration.ofMinutes(5)));
		assertThrows(IllegalArgumentException.class,
				() -> reads.periods(exact, MeasurementBucketPeriod.RAW, Duration.ofMinutes(5)));
		assertThrows(IllegalArgumentException.class, () -> reads.series(exact, Duration.ZERO));
		assertThrows(IllegalArgumentException.class, () -> reads.series(exact, Duration.ofSeconds(-1)));
		verifyNoInteractions(repository);
	}

	@Test
	void testSampleAverageRoundsOnceHalfEvenAndCombinesByExactSumAndCount() {
		var one = new SampleStatistics(1, new BigDecimal("10"), new BigDecimal("10"), new BigDecimal("10"));
		var three = new SampleStatistics(3, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
		assertEquals(new BigDecimal("2.500000"), one.combine(three).average());
		assertEquals(one, one.combine(SampleStatistics.empty()));
		assertEquals(one, SampleStatistics.empty().combine(one));
		assertNull(SampleStatistics.empty().average());
		var down = new SampleStatistics(2, BigDecimal.ZERO, new BigDecimal("0.000001"), new BigDecimal("0.000001"));
		var up = new SampleStatistics(2, new BigDecimal("0.000001"), new BigDecimal("0.000002"), new BigDecimal("0.000003"));
		assertEquals(new BigDecimal("0.000000"), down.average());
		assertEquals(new BigDecimal("0.000002"), up.average());
		assertThrows(IllegalArgumentException.class, () -> new SampleStatistics(0, BigDecimal.ZERO, null, BigDecimal.ZERO));
	}

	@Test
	void testAllResolutionsStayBoundedAtStorageEdgesAndThreeDstTransitionsFitYearWindow() {
		var maximum = Instant.ofEpochSecond(253402300799L);
		for (var period : List.of(MeasurementBucketPeriod.MINUTE, MeasurementBucketPeriod.HOUR,
				MeasurementBucketPeriod.DAY, MeasurementBucketPeriod.WEEK, MeasurementBucketPeriod.MONTH,
				MeasurementBucketPeriod.QUARTER, MeasurementBucketPeriod.YEAR)) {
			assertEquals(1, period.spans(new MeasurementWindow("room", maximum, maximum.plusSeconds(1))).size());
		}
		var year = new MeasurementWindow("room", Instant.parse("2025-03-29T00:00:00Z"),
				Instant.parse("2026-03-30T00:00:00Z"));
		assertEquals(MeasurementBucketPeriod.DAY, MeasurementBucketPeriod.automatic(year));
	}

	private static MeasurementWindow window(String from, String to) {
		return new MeasurementWindow("room", Instant.parse(from), Instant.parse(to));
	}
}
