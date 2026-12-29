package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;
import nl.tufa.poc.bme680.remeha.application.RemehaCollector;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;

@Timeout(20)
class RemehaCollectorTest {
	private final RemehaTestClock clock = new RemehaTestClock();
	private RemehaAuthentication auth;
	private RemehaDashboardClient client;
	private RemehaCollectionStore store;
	private RemehaCollectionStore.Claim claim;
	private RemehaCollector collector;

	@BeforeEach
	void setup() {
		auth = mock(RemehaAuthentication.class);
		client = mock(RemehaDashboardClient.class);
		store = mock(RemehaCollectionStore.class);
		claim = new RemehaCollectionStore.Claim("fixture-source", "fixture-owner", clock.instant().plusSeconds(120));
		when(store.claim(any())).thenReturn(Optional.of(claim));
		when(auth.access()).thenReturn(new RemehaAuthentication.Access("fixture-token", 5));
		when(store.current(any(), anyLong(), any())).thenReturn(true);
		when(client.dashboard(any(), any())).thenAnswer(call -> new RemehaDashboard(call.getArgument(1), List.of()));
		collector = open(true, 60);
	}

	@Test
	void testProcessSwitchAndUnavailableClaimNeverObtainTokens() {
		open(false, 60).runOnce();
		verifyNoInteractions(store, auth, client);
		when(store.claim(any())).thenReturn(Optional.empty());
		collector.runOnce();
		verifyNoInteractions(auth, client);
		assertThrows(IllegalArgumentException.class, () -> open(true, 59));
		assertThrows(IllegalArgumentException.class, () -> open(true, 3601));
	}

	@Test
	void testDatabaseOutageUsesLocalFakeClockBackoffBeforeAnyProviderCall() {
		when(store.claim(any())).thenThrow(new RemehaCollectionFailure(Reason.STORAGE));
		collector.runOnce();
		for (int i = 0; i < 20; i++) {
			collector.runOnce();
		}
		verify(store, times(1)).claim(any());
		clock.advance(59);
		collector.runOnce();
		verify(store, times(1)).claim(any());
		clock.advance(1);
		collector.runOnce();
		verify(store, times(2)).claim(any());
		verifyNoInteractions(auth, client);
	}

	@Test
	void testNoOverlappingWorkAndShutdownDiscardsLateResponse() throws Exception {
		var entered = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		doAnswer(call -> {
			entered.countDown();
			assertTrue(release.await(10, TimeUnit.SECONDS));
			return new RemehaDashboard(call.getArgument(1), List.of());
		}).when(client).dashboard(any(), any());
		try (var executor = Executors.newSingleThreadExecutor()) {
			var pending = executor.submit(collector::runOnce);
			try {
				assertTrue(entered.await(10, TimeUnit.SECONDS));
				collector.runOnce();
				verify(client, times(1)).dashboard(any(), any());
				collector.close();
			} finally {
				release.countDown();
			}
			pending.get(10, TimeUnit.SECONDS);
		}
		collector.runOnce();
		assertFalse(collector.available());
		verify(store, never()).succeeded(any(), anyLong(), any(), any(), any());
		verify(store, times(1)).claim(any());
	}

	@Test
	void testStorageRetryUsesExactSameSnapshotAndDoesNotRefetch() {
		when(store.succeeded(any(), anyLong(), any(), any(), any()))
				.thenThrow(new RemehaSnapshotFailure(RemehaSnapshotFailure.Reason.STORAGE)).thenReturn(true);
		collector.runOnce();
		var snapshot = org.mockito.ArgumentCaptor.forClass(nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot.class);
		verify(store, times(2)).succeeded(eq(claim), eq(5L), snapshot.capture(), eq(clock.instant()), eq(Duration.ofSeconds(60)));
		assertTrue(snapshot.getAllValues().getFirst() == snapshot.getAllValues().getLast());
		verify(client, times(1)).dashboard(any(), any());
	}

	@Test
	void testStorageRetryIsLimitedToTwoAttemptsAndFailureNeverReportsSuccess() {
		when(store.succeeded(any(), anyLong(), any(), any(), any()))
				.thenThrow(new RemehaSnapshotFailure(RemehaSnapshotFailure.Reason.STORAGE));
		collector.runOnce();
		verify(store, times(2)).succeeded(any(), anyLong(), any(), any(), any());
		verify(store).failed(eq(claim), eq(5L), eq(Reason.STORAGE), eq(null), eq(clock.instant()));
		verify(client, times(1)).dashboard(any(), any());
	}

	@Test
	void testFenceIsCheckedAfterAccessAndBeforeDashboardRequest() {
		when(store.current(any(), anyLong(), any())).thenReturn(false);
		collector.runOnce();
		verifyNoInteractions(client);
		verify(store, never()).succeeded(any(), anyLong(), any(), any(), any());
	}

	private RemehaCollector open(boolean available, long seconds) {
		return new RemehaCollector(auth, client, store, clock, Duration.ofSeconds(seconds), available);
	}
}
