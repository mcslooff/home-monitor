package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotOverview;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaOverviewWindow;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaReadingView;

class ReadRemehaTest {
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");
	private static final String KEY = RemehaReadingKey.of("fixture-a");
	private final RemehaCollectionStore collection = mock(RemehaCollectionStore.class);
	private final RemehaCollectionSettingsStore settings = mock(RemehaCollectionSettingsStore.class);
	private final RemehaSnapshotRepository snapshots = mock(RemehaSnapshotRepository.class);
	private final RemehaEnergyRepository energy = mock(RemehaEnergyRepository.class);
	private final ReadRemeha service = new ReadRemeha(collection, settings, snapshots, energy, Clock.fixed(NOW, ZoneOffset.UTC), true);

	@BeforeEach
	void setup() {
		when(collection.status()).thenReturn(new RemehaCollectionStore.Status("fixture-source",
				RemehaCollectionStore.Outcome.AUTHENTICATION, NOW.minusSeconds(30), NOW.minusSeconds(600), NOW, null, 0));
		when(settings.current()).thenReturn(RemehaCollectionSettings.defaults());
		when(snapshots.latest("fixture-source")).thenReturn(Optional.of(snapshot(NOW.minusSeconds(600), "1.5")));
		when(snapshots.history(any())).thenReturn(new RemehaSnapshotPage(List.of(), null));
		when(snapshots.overview(any())).thenReturn(new RemehaSnapshotOverview(RemehaSnapshotOverview.Status.COMPLETE, List.of()));
		when(energy.periods(any(), eq(64))).thenReturn(List.of());
	}

	@Test
	void testPausedCollectionStillReadsWholeLatestSnapshotWithoutAdmissionOrMutation() {
		var current = service.current();
		assertEquals(RemehaCollectionStore.Outcome.AUTHENTICATION, current.status().outcome());
		assertEquals(Duration.ofMinutes(30), current.staleAfter());
		assertTrue(service.appliance(current, KEY).isPresent());
		verify(collection, never()).claim(any());
		verify(snapshots, never()).store(any());
		verify(settings, never()).save(any());
		when(snapshots.latest("fixture-source")).thenReturn(Optional.of(new RemehaSnapshot("fixture-source",
				new RemehaResponseReader().dashboard("{\"appliances\":[]}".getBytes(StandardCharsets.UTF_8), NOW))));
		assertTrue(RemehaReadingView.current(service.current()).devices().isEmpty());
	}

	@Test
	void testHistoryHasFixedWindowExclusiveCursorAndBoundedPageSize() {
		Instant cursor = NOW.minusSeconds(600);
		var history = service.history(KEY, null, null, NOW.minusSeconds(86400).toString(), NOW.toString(), null, cursor.toString());
		assertEquals(NOW.minusSeconds(86400), history.from());
		var captured = ArgumentCaptor.forClass(RemehaSnapshotWindow.class);
		verify(snapshots).history(captured.capture());
		assertEquals(20, captured.getValue().limit());
		assertEquals(cursor, captured.getValue().upperExclusive());
		var overview = ArgumentCaptor.forClass(RemehaOverviewWindow.class);
		verify(snapshots).overview(overview.capture());
		assertEquals(history.from(), overview.getValue().from());
		assertEquals(history.to(), overview.getValue().to());
		assertEquals("fixture-source", overview.getValue().sourceId());
		assertThrows(IllegalArgumentException.class, () -> service.history(KEY, "operatingMode", null, null, null, null, null));
		assertThrows(IllegalArgumentException.class, () -> service.history(KEY, "ROOM_TEMPERATURE", null, null, null, null, null));
		assertThrows(IllegalArgumentException.class, () -> service.history(KEY, null, null, NOW.minus(Duration.ofDays(32)).toString(), NOW.toString(), null, null));
		assertThrows(IllegalArgumentException.class, () -> service.history(KEY, null, null, NOW.toString(), NOW.toString(), null, null));
	}

	@Test
	void testMissingValuesBreakTrendAndDoNotBecomeZeroOrReuseOlderValues() {
		when(snapshots.history(any())).thenReturn(new RemehaSnapshotPage(List.of(
				snapshot(NOW.minusSeconds(60), "3"),
				snapshot(NOW.minusSeconds(120), "null"),
				snapshot(NOW.minusSeconds(180), "1")), null));
		var view = RemehaReadingView.history(service.history(KEY, null, null, null, null, null, null));
		assertEquals("Geen waarde (null)", view.rows().get(1).value());
		assertEquals(2, view.chart().segments().size());
		assertEquals(2, view.chart().points().size());
		assertFalse(view.chart().segments().getFirst().contains(" "));
	}

	@Test
	void testKeysAreCanonicalBoundedAndNotAnAuthorizationBoundary() {
		assertEquals("fixture-a", RemehaReadingKey.identity(KEY));
		assertEquals("zone / café", RemehaReadingKey.identity(RemehaReadingKey.of("zone / café")));
		for (String key : List.of("", "../bad", "x".repeat(685), "_w", "YQ==")) {
			assertThrows(IllegalArgumentException.class, () -> RemehaReadingKey.identity(key));
		}
	}

	@Test
	void testEnergyQueriesOnlyOneBoundedPageAndDoesNotInterpretAbsenceAsZero() {
		var result = service.energy(KEY, "MONTHLY", null, null, null);
		assertTrue(result.periods().isEmpty());
		assertEquals("Nog geen energie-ophaalstatus vastgelegd", RemehaReadingView.energy(result).outcome());
		verify(energy).periods(any(), eq(64));
		verify(energy).status("fixture-source", "fixture-a", nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity.MONTHLY);
		assertThrows(IllegalArgumentException.class, () -> service.energy(KEY, "DAILY",
				NOW.minus(Duration.ofDays(8)).toString(), NOW.toString(), null));
		assertThrows(IllegalArgumentException.class, () -> service.energy(KEY, "DAILY", null, null, NOW.toString()));
	}

	@Test
	void testCollectionAgeOfflineAndMissingSourceTimestampRemainIndependent() {
		when(snapshots.latest("fixture-source")).thenReturn(Optional.of(new RemehaSnapshot("fixture-source",
				new RemehaResponseReader().dashboard("""
						{"appliances":[{"applianceId":"fixture-a","applianceOnline":false,"currentTimestamp":"0001-01-01T00:00:00Z"}]}
						""".getBytes(StandardCharsets.UTF_8), NOW.minusSeconds(7200)))));
		var view = RemehaReadingView.current(service.current());
		assertEquals("Verouderde gegevens", view.freshness());
		assertEquals("Offline (volgens provider)", view.devices().getFirst().online());
		assertTrue(view.devices().getFirst().sourceTime().contains("Niet beschikbaar"));
		assertTrue(view.needsManagement());
		assertTrue(view.collectionState().contains("opnieuw worden aangemeld"));
	}

	private RemehaSnapshot snapshot(Instant at, String pressure) {
		return new RemehaSnapshot("fixture-source", new RemehaResponseReader().dashboard(
				("{\"appliances\":[{\"applianceId\":\"fixture-a\",\"waterPressure\":" + pressure + "}]}").getBytes(StandardCharsets.UTF_8), at));
	}
}
