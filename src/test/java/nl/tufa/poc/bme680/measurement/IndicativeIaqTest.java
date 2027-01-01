package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.infrastructure.web.IaqReadingView;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;
import nl.tufa.poc.bme680.measurement.domain.model.IndicativeIaq;
import nl.tufa.poc.bme680.measurement.domain.model.IaqReference;

class IndicativeIaqTest {
	private static final Instant END = Instant.parse("2027-01-01T12:00:00Z");
	private static final IaqReference.Window WINDOW = new IaqReference.Window("sensor", END, 1, 1);

	@Test
	void testApprovedMappingIsUnitIndependentClampedAndNeverUsesRawGas() {
		var reference = reference("100");
		for (var example : java.util.Map.of("120", 0, "100", 0, "90", 50, "80", 100, "50", 250, "30", 350, "10", 450).entrySet()) {
			var value = IndicativeIaq.evaluate(stored(example.getKey()), false, reference, false);
			assertEquals(example.getValue(), value.index());
			assertEquals(example.getValue(), IndicativeIaq.evaluate(stored(new BigDecimal(example.getKey()).multiply(BigDecimal.valueOf(1000)).toString()),
					false, reference("100000"), false).index());
		}
		var above = IndicativeIaq.evaluate(stored("120"), false, reference, false);
		assertEquals(new BigDecimal("1.2"), above.ratio());
		assertEquals(500, IndicativeIaq.evaluate(stored("0.000001"), false, reference, false).index());
	}

	@Test
	void testHalfEvenRoundingAndEveryColorBoundaryUseTheSameDisplayedInteger() {
		assertEquals(50, IndicativeIaq.evaluate(stored("89.9"), false, reference("100"), false).index());
		assertEquals(52, IndicativeIaq.evaluate(stored("89.7"), false, reference("100"), false).index());
		int[] boundaries = {0, 50, 51, 100, 101, 150, 151, 200, 201, 250, 251, 350, 351, 500};
		for (int index = 0; index < boundaries.length; index++) {
			int score = boundaries[index];
			var resistance = BigDecimal.valueOf(500 - score).divide(BigDecimal.valueOf(5));
			if (score == 500) resistance = new BigDecimal("0.000001");
			var value = IndicativeIaq.evaluate(stored(resistance.toString()), false, reference("100"), false);
			var view = IaqReadingView.from(value, END);
			assertEquals(Integer.toString(score), view.value());
			assertEquals("iaq-band-" + index / 2, view.indicatorClass());
		}
	}

	@Test
	void testMissingUnsupportedZeroAndFutureAreNotGoodZeroScores() {
		var missing = AirProperties.builder().version(1).build();
		for (var invalid : List.of(AirProperties.builder().build(), missing, stored("0"), stored("-1"),
				AirProperties.builder().version(2).compensatedGasResistance(BigDecimal.TEN).build())) {
			var value = IndicativeIaq.evaluate(invalid, false, reference("100"), false);
			assertFalse(value.available());
			assertNull(value.index());
			assertEquals("iaq-missing", IaqReadingView.from(value, END).indicatorClass());
		}
		assertEquals(IndicativeIaq.Status.FUTURE_MEASUREMENT,
				IndicativeIaq.evaluate(stored("100"), true, reference("100"), false).status());
		assertEquals(IndicativeIaq.Status.REFERENCE_UNAVAILABLE,
				IndicativeIaq.evaluate(stored("100"), false, null, true).status());
	}

	@Test
	void testNearestRankHasOneVotePerFilledHourWithExactMeansAndMinimumCoverage() {
		var hours = new ArrayList<IaqReference.Hour>();
		for (int index = 1; index <= 80; index++) {
			int count = index == 30 ? 3600 : 1;
			hours.add(new IaqReference.Hour("sensor", END.minus(index, ChronoUnit.HOURS),
					BigDecimal.valueOf((long) index * count), count));
		}
		var reference = IaqReference.from(WINDOW, hours, END);
		assertEquals(new BigDecimal("72"), reference.baseline());
		assertEquals(80, reference.filledHours());
		assertFalse(IaqReference.from(WINDOW, hours.subList(0, 71), END).available());
		assertTrue(IaqReference.from(WINDOW, hours.subList(0, 72), END).available());
		assertEquals(IndicativeIaq.Status.INSUFFICIENT_REFERENCE,
				IndicativeIaq.evaluate(stored("1"), false, IaqReference.from(WINDOW, List.of(), END), false).status());
		var foreign = new IaqReference.Hour("other", END.minusSeconds(3600), BigDecimal.ONE, 1);
		assertThrows(IllegalArgumentException.class, () -> IaqReference.from(WINDOW, List.of(foreign), END));
		assertThrows(IllegalArgumentException.class, () -> IaqReference.from(WINDOW, List.of(hours.getFirst(), hours.getFirst()), END));
	}

	@Test
	void testExactRationalBaselineDoesNotIntroduceAnIntermediateRoundingAtAHalfEvenTie() {
		var reference = new IaqReference(WINDOW, 72, END.minusSeconds(72 * 3600L), END.minusSeconds(3600),
				BigDecimal.valueOf(3), 7, END);
		// 500 * (1 - 0.3 / (3/7)) = 150 exactly, despite the repeating baseline decimal.
		assertEquals(150, IndicativeIaq.evaluate(stored("0.3"), false, reference, false).index());
	}

	private static AirProperties stored(String value) {
		return AirProperties.builder().version(1).compensatedGasResistance(new BigDecimal(value)).build();
	}

	private static IaqReference reference(String value) {
		var hours = java.util.stream.IntStream.rangeClosed(1, 72).mapToObj(index ->
				new IaqReference.Hour("sensor", END.minus(index, ChronoUnit.HOURS), new BigDecimal(value), 1)).toList();
		return IaqReference.from(WINDOW, hours, END);
	}
}
