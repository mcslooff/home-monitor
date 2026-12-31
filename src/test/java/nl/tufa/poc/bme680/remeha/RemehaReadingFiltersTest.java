package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaReadingFilters;

class RemehaReadingFiltersTest {
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");

	@Test
	void testHistoryPresetsAreExplicitBoundedAndReplaceDates() {
		for (String preset : new String[]{"24h", "7d", "31d"}) {
			var form = parse(false, "range", preset, "from", "not-a-date", "to", "not-a-date");
			assertTrue(form.valid());
			assertEquals(NOW, form.end());
			assertEquals(preset.equals("24h") ? 1 : Integer.parseInt(preset.replace("d", "")),
					Duration.between(form.start(), form.end()).toDays());
		}
		assertFalse(parse(false, "range", "180d").valid());
	}

	@Test
	void testLocalDatesUseAmsterdamNotServerTimezoneAndKeepHalfOpenInstants() {
		var winter = parse(false, "from", "2026-12-29T13:00", "to", "2026-12-30T13:00");
		assertTrue(winter.valid());
		assertEquals(NOW, winter.end());
		assertEquals(NOW.minusSeconds(86400), winter.start());
		var spring = parse(false, "from", "2026-03-29T00:00", "to", "2026-03-30T00:00");
		assertTrue(spring.valid());
		assertEquals(23, Duration.between(spring.start(), spring.end()).toHours());
		var autumn = parse(false, "from", "2026-10-25T00:00", "to", "2026-10-26T00:00");
		assertTrue(autumn.valid());
		assertEquals(25, Duration.between(autumn.start(), autumn.end()).toHours());
	}

	@Test
	void testGapIsRejectedAndOverlapRequiresAnExplicitValidOffset() {
		var gap = parse(false, "from", "2026-03-29T02:30", "to", "2026-03-30T00:00");
		assertTrue(gap.errors().get("from").contains("bestaat niet"));
		var overlap = parse(false, "from", "2026-10-25T02:30", "to", "2026-10-25T04:00");
		assertTrue(overlap.errors().get("from").contains("twee keer"));
		var early = parse(false, "from", "2026-10-25T02:30", "fromOffset", "+02:00", "to", "2026-10-25T04:00");
		var late = parse(false, "from", "2026-10-25T02:30", "fromOffset", "+01:00", "to", "2026-10-25T04:00");
		assertTrue(early.valid());
		assertTrue(late.valid());
		assertEquals(Duration.ofHours(1), Duration.between(early.start(), late.start()));
		assertFalse(parse(false, "from", "2026-10-25T02:30", "fromOffset", "+03:00", "to", "2026-10-25T04:00").valid());
	}

	@Test
	void testLegacyOffsetLinksKeepExactSubsecondsAndOverlapChoiceOnResubmit() {
		var form = parse(false, "from", "2026-10-25T02:30:00.123456789+02:00", "to", "2026-10-25T02:30:00.123456789+01:00");
		assertTrue(form.valid());
		assertEquals("+02:00", form.fromOffset());
		assertEquals("+01:00", form.toOffset());
		assertEquals("text", form.fromType());
		assertEquals("datetime-local", parse(false, "from", "2026-12-29T13:00:00.123", "to", "2026-12-30T13:00").fromType());
		var resubmitted = parse(false, "from", form.from(), "fromOffset", form.fromOffset(),
				"to", form.to(), "toOffset", form.toOffset());
		assertEquals(form.start(), resubmitted.start());
		assertEquals(form.end(), resubmitted.end());
	}

	@Test
	void testCategoryChangeKeepsDatesAndRequiresExplicitSmallerWindow() {
		var monthly = parse(true, "granularity", "MONTHLY");
		assertTrue(monthly.valid());
		var daily = parse(true, "granularity", "DAILY", "from", monthly.from(), "to", monthly.to());
		assertFalse(daily.valid());
		assertTrue(daily.errors().get("to").contains("7 dagen"));
		assertEquals(monthly.start(), daily.start());
		assertEquals(monthly.end(), daily.end());
		var corrected = parse(true, "granularity", "DAILY", "from", monthly.from(), "to", monthly.to(), "range", "7d");
		assertTrue(corrected.valid());
		assertEquals(7, Duration.between(corrected.start(), corrected.end()).toDays());
		assertEquals(2, corrected.presets().size());
	}

	@Test
	void testAllEnergyCategoriesEnforceElapsedTimeLimits() {
		for (String category : new String[]{"DAILY", "MONTHLY", "YEARLY"}) {
			int days = category.equals("DAILY") ? 7 : category.equals("MONTHLY") ? 370 : 1100;
			assertTrue(parse(true, "granularity", category, "from", NOW.minus(Duration.ofDays(days)).toString(), "to", NOW.toString()).valid());
			assertFalse(parse(true, "granularity", category, "from", NOW.minus(Duration.ofDays(days)).minusNanos(1).toString(),
					"to", NOW.toString()).valid());
		}
	}

	@Test
	void testCombinedSelectionCarriesItsOwnScopeWithoutChoosingArbitraryZones() {
		String zone = RemehaReadingKey.of("living");
		var selected = parse(false, "selection", "ROOM_TEMPERATURE:" + zone);
		assertTrue(selected.valid());
		assertEquals("ROOM_TEMPERATURE", selected.metric());
		assertEquals(zone, selected.zone());
		assertFalse(parse(false, "selection", "ROOM_TEMPERATURE").valid());
		assertFalse(parse(false, "selection", "WATER_PRESSURE:" + zone).valid());
		assertFalse(parse(false, "selection", "SET_POINT:" + zone, "zone", zone).valid());
		assertTrue(parse(false, "metric", "SET_POINT", "zone", zone).valid());
	}

	@Test
	void testInvalidBoundariesSelectionsAndContinuationsAreNotQueriedAsDefaults() {
		assertFalse(parse(false, "from", "", "to", "").valid());
		assertFalse(parse(false, "from", "2026-12-30T13:00").valid());
		assertFalse(parse(false, "from", "2026-12-30T13:00", "to", "2026-12-30T13:00").valid());
		assertFalse(parse(false, "metric", "not-supported").valid());
		assertFalse(parse(true, "granularity", "not-supported").valid());
		assertFalse(parse(false, "before", NOW.toString()).valid());
		assertFalse(parse(true, "after", NOW.minus(Duration.ofDays(4)).toString()).valid());
		var duplicate = Map.of("range", new String[]{"24h", "7d"});
		assertFalse(RemehaReadingFilters.parse(duplicate, NOW, false).valid());
	}

	@Test
	void testEnergySeriesSelectionUsesAnExplicitAllowlistAndKeepsTheSameWindow() {
		var defaults = parse(true);
		assertEquals("HEATING_CONSUMED", defaults.series());
		for (var series : nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaEnergySeries.values()) {
			var selected = parse(true, "series", series.name(), "from", defaults.from(), "to", defaults.to());
			assertTrue(selected.valid());
			assertEquals(series.name(), selected.series());
			assertEquals(defaults.start(), selected.start());
			assertEquals(defaults.end(), selected.end());
		}
		assertTrue(parse(true, "series", "unsupported").errors().containsKey("series"));
	}

	private RemehaReadingFilters.Form parse(boolean energy, String... values) {
		var parameters = new HashMap<String, String[]>();
		for (int i = 0; i < values.length; i += 2) parameters.put(values[i], new String[]{values[i + 1]});
		return RemehaReadingFilters.parse(parameters, NOW, energy);
	}
}
