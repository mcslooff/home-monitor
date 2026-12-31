package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergySample;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaEnergyChart;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaEnergySeries;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaReadingView;

class RemehaEnergyPresentationTest {
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");

	@Test
	void testAllSixSeriesMapToTheirOwnProviderFieldWithoutSumming() {
		var data = energy(Granularity.DAILY, """
				[{"timeStamp":"2026-12-29T00:00:00+02:00","heatingEnergyConsumed":1.25,"hotWaterEnergyConsumed":2.5,
				"coolingEnergyConsumed":3.75,"heatingEnergyDelivered":4.125,"hotWaterEnergyDelivered":5.25,"coolingEnergyDelivered":6.375}]
				""");
		var expected = Map.of(RemehaEnergySeries.HEATING_CONSUMED, "1.25", RemehaEnergySeries.HOT_WATER_CONSUMED, "2.5",
				RemehaEnergySeries.COOLING_CONSUMED, "3.75", RemehaEnergySeries.HEATING_DELIVERED, "4.125",
				RemehaEnergySeries.HOT_WATER_DELIVERED, "5.25", RemehaEnergySeries.COOLING_DELIVERED, "6.375");
		expected.forEach((series, value) -> {
			var view = RemehaReadingView.energy(data, series);
			assertEquals(value, view.rows().getFirst().selectedValue());
			assertEquals("2026-12-29T00:00:00+02:00", view.rows().getFirst().providerTime());
			assertEquals(2, view.rows().getFirst().revision());
			assertEquals(6, view.seriesChoices().size());
			assertEquals(1, view.chart().bars().size());
			assertTrue(view.chart().labels().getFirst().label().length() <= 20);
			assertTrue(view.chart().bars().getFirst().title().contains(value + " kWh"));
		});
		assertEquals("HEATING_CONSUMED", RemehaReadingView.energy(data).series());
	}

	@Test
	void testNullMissingAndZeroStayDifferentAndPrecisionIsUnchanged() {
		var view = RemehaReadingView.energy(energy(Granularity.DAILY, """
				[{"timeStamp":"2026-12-29T00:00:00Z","heatingEnergyConsumed":0},
				{"timeStamp":"2026-12-29T01:00:00Z","heatingEnergyConsumed":null},
				{"timeStamp":"2026-12-29T02:00:00Z"},
				{"timeStamp":"2026-12-29T03:00:00Z","heatingEnergyConsumed":1.123456789012345678901}]
				"""));
		assertEquals(List.of("0", "Geen waarde (null)", "Niet aangeleverd", "1.123456789012345678901"),
				view.rows().stream().map(RemehaReadingView.EnergyRow::selectedValue).toList());
		assertTrue(view.chart().bars().getFirst().zero());
		assertFalse(view.chart().bars().get(1).available());
		assertFalse(view.chart().bars().get(2).available());
		assertEquals(2, view.chart().numericCount());
		assertTrue(view.chart().bars().getLast().title().contains("1.123456789012345678901"));
	}

	@Test
	void testCategoryLabelsDoNotRelabelOriginalTimestampsOrAlterTheWindow() {
		for (var granularity : Granularity.values()) {
			var view = RemehaReadingView.energy(energy(granularity, "[{\"timeStamp\":\"2026-12-29T00:00:00Z\",\"heatingEnergyConsumed\":1}]"));
			assertTrue(view.categoryLabel().contains(granularity.name()));
			assertEquals(NOW.toString(), view.to());
			assertEquals("2026-12-29T00:00:00Z", view.rows().getFirst().providerTime());
		}
	}

	@Test
	void testEmptySeriesHasNoInventedChartAndThePageBudgetIsHard() {
		assertEquals(0, RemehaReadingView.energy(energy(Granularity.DAILY, "[]")).chart().numericCount());
		var missing = energy(Granularity.DAILY, "[{\"timeStamp\":\"2026-12-29T00:00:00Z\"}]");
		assertTrue(RemehaReadingView.energy(missing).chart().bars().isEmpty());
		var row = missing.periods().getFirst();
		assertThrows(IllegalArgumentException.class,
				() -> RemehaEnergyChart.create(java.util.Collections.nCopies(65, row), RemehaEnergySeries.HEATING_CONSUMED));
	}

	@Test
	void testNegativeAndExtremeProviderValuesHaveFiniteGeometryWithoutConvertingUnits() {
		var view = RemehaReadingView.energy(energy(Granularity.DAILY, """
				[{"timeStamp":"2026-12-29T00:00:00Z","heatingEnergyConsumed":-1e999},
				{"timeStamp":"2026-12-29T01:00:00Z","heatingEnergyConsumed":1e999}]
				"""));
		for (var bar : view.chart().bars()) {
			assertTrue(Double.isFinite(Double.parseDouble(bar.height())));
			assertTrue(Double.parseDouble(bar.height()) >= 0);
			assertTrue(Double.isFinite(Double.parseDouble(bar.y())));
		}
		assertEquals("130.00", view.chart().baseline());
	}

	@Test
	void testSixtyFourNumericPeriodsAreAllRetainedInTheWideChart() {
		String data = java.util.stream.IntStream.range(0, 64).mapToObj(i ->
				"{\"timeStamp\":\"" + NOW.minusSeconds((65L - i) * 3600) + "\",\"heatingEnergyConsumed\":" + i + "}")
				.collect(java.util.stream.Collectors.joining(",", "[", "]"));
		var view = RemehaReadingView.energy(energy(Granularity.DAILY, data));
		assertEquals(64, view.rows().size());
		assertEquals(64, view.chart().bars().size());
		assertEquals(64, view.chart().numericCount());
		assertTrue(view.chart().width() > 800);
		assertTrue(view.chart().bars().getFirst().zero());
	}

	private ReadRemeha.Energy energy(Granularity granularity, String data) {
		var request = new RemehaEnergyRequest("fixture-source", "fixture", granularity, NOW.minusSeconds(3 * 86400), NOW);
		var response = new RemehaResponseReader().energy(("{\"data\":" + data + "}").getBytes(StandardCharsets.UTF_8));
		var stored = response.data().stream().map(p -> new RemehaEnergyRepository.Stored(2,
				new RemehaEnergySample(request, NOW, response.startDateTimeUsed(), response.endDateTimeUsed(), p))).toList();
		var state = new RemehaCollectionStore.Status("fixture-source", RemehaCollectionStore.Outcome.SUCCESS, NOW, NOW, NOW, null, 0);
		var current = new ReadRemeha.Current(state, null, NOW, Duration.ofMinutes(30), true);
		return new ReadRemeha.Energy(current, RemehaReadingKey.of("fixture"), granularity, request.from(), request.to(), stored, null, null);
	}
}
