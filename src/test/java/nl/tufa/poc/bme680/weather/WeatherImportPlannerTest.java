package nl.tufa.poc.bme680.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.weather.application.WeatherImportPlanner;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow.Kind;

class WeatherImportPlannerTest {
	private final WeatherImportPlanner planner = new WeatherImportPlanner();
	private static final Instant START = Instant.parse("2026-01-01T12:00:00Z");

	@Test
	void testFirstEligibleSourcePointIsAfterActivationAndPublicationDelay() {
		var progress = planner.initialize(START.plusNanos(1));
		assertEquals(START.plusNanos(1), progress.activatedAt());
		assertEquals(START.plusSeconds(795), progress.nextLiveAt());
		assertTrue(planner.plan(progress, START.plusSeconds(794)).isEmpty());
		var window = planner.plan(progress, START.plusSeconds(795)).orElseThrow();
		assertEquals(Kind.LIVE, window.kind());
		assertEquals(START.plusSeconds(600), window.from());
		assertEquals(START.plusSeconds(601), window.to());
		var complete = planner.complete(progress, window, START.plusSeconds(796), window.from(), false);
		assertEquals(START.plusSeconds(1395), complete.nextLiveAt());
		assertEquals(window.from(), complete.lastGoodMeasuredAt());
	}

	@Test
	void testRepairClampsToActivationAndSevenDaysAndUsesDailyChunks() {
		var progress = planner.initialize(START).toBuilder()
				.nextLiveAt(START.plus(Duration.ofDays(8)).plusSeconds(600))
				.nextRepairPassAt(START).build();
		var window = planner.plan(progress, START.plus(Duration.ofDays(8))).orElseThrow();
		assertEquals(Kind.REPAIR, window.kind());
		assertEquals(START.plus(Duration.ofDays(1)), window.from());
		assertEquals(Duration.ofDays(1), Duration.between(window.from(), window.to()));
		assertFalse(window.completesRepairPass());
	}

	@Test
	void testLiveHasPriorityAndRepairLeavesRoomForNextLiveSlot() {
		var progress = planner.initialize(START).toBuilder()
				.nextLiveAt(START.plusSeconds(3600)).nextRepairPassAt(START).build();
		assertTrue(planner.plan(progress, START.plusSeconds(3500)).isEmpty());
		assertEquals(Kind.LIVE, planner.plan(progress, START.plusSeconds(3600)).orElseThrow().kind());
	}

	@Test
	void testRestartResumesPendingWindowAndExpiresTooOldPendingWork() {
		var initial = planner.initialize(START);
		var pending = new WeatherImportWindow(Kind.LIVE, START, START.plusSeconds(1), false);
		var progress = initial.toBuilder().pending(pending).build();
		assertEquals(pending, planner.plan(progress, START.plusSeconds(600)).orElseThrow());
		var later = planner.plan(progress, START.plus(Duration.ofDays(8))).orElseThrow();
		assertEquals(Kind.LIVE, later.kind());
		assertFalse(later.from().isBefore(START.plus(Duration.ofDays(1))));
	}

	@Test
	void testCompletedRepairPassWaitsAndNeverRegressesGoodMeasurementTime() {
		var progress = planner.initialize(START).toBuilder().lastGoodMeasuredAt(START.plusSeconds(3600)).build();
		var window = new WeatherImportWindow(Kind.REPAIR, START, START.plusSeconds(600), true);
		var updated = planner.complete(progress, window, START.plusSeconds(7200), START, true);
		assertEquals(START.plusSeconds(3600), updated.lastGoodMeasuredAt());
		assertEquals(START.plusSeconds(7200).plus(Duration.ofHours(6)), updated.nextRepairPassAt());
		assertEquals(null, updated.lastSuccessfulImportAt());
	}
}
