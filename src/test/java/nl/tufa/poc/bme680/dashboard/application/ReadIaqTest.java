package nl.tufa.poc.bme680.dashboard.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.measurement.application.MeasurementReadException;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;
import nl.tufa.poc.bme680.measurement.domain.model.IndicativeIaq;
import nl.tufa.poc.bme680.measurement.domain.model.IaqReference;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;

class ReadIaqTest {
	private static final Instant NOW = Instant.parse("2027-01-01T12:30:00Z");
	private final ReadMeasurements reads = mock(ReadMeasurements.class);

	@Test
	void testReadPortRejectsTwentySixSensorWindowsBeforeRepositoryAccess() {
		var repository = mock(MeasurementReadRepository.class);
		var service = new ReadMeasurements(repository);
		var windows = java.util.stream.IntStream.range(0, 26).mapToObj(index ->
				new IaqReference.Window("sensor" + index, NOW.truncatedTo(java.time.temporal.ChronoUnit.HOURS), 1, 1)).toList();
		assertThrows(IllegalArgumentException.class, () -> service.iaqHours(windows));
		verifyNoInteractions(repository);
	}

	@Test
	void testOneColdBatchWarmReferencesAndAlwaysFreshCurrentRows() {
		when(reads.iaqHours(anyList())).thenAnswer(call -> hours(call.getArgument(0), "100"));
		var service = new ReadIaq(reads);
		var rows = List.of(row("a", "90"), row("b", "50"));
		var cold = service.read(rows, NOW);
		assertEquals(50, cold.get("a").index());
		assertEquals(250, cold.get("b").index());
		assertEquals(150, service.read(List.of(row("a", "70")), NOW.plusSeconds(60)).get("a").index());
		verify(reads, times(1)).iaqHours(anyList());
		service.read(rows, NOW.plusSeconds(15 * 60));
		verify(reads, times(2)).iaqHours(anyList());
		// New service, same already stored history: no artificial post-restart warm-up.
		assertEquals(50, new ReadIaq(reads).read(rows, NOW).get("a").index());
	}

	@Test
	void testNewReferenceHourIsANewKeyAndFailureNeverReusesExpiredSuccess() {
		when(reads.iaqHours(anyList())).thenAnswer(call -> hours(call.getArgument(0), "100"));
		var service = new ReadIaq(reads);
		assertEquals(50, service.read(List.of(row("a", "90")), NOW).get("a").index());
		var next = row("a", "90").toBuilder().measuredAt(NOW.plusSeconds(3600)).build();
		service.read(List.of(next), NOW.plusSeconds(3600));
		verify(reads, times(2)).iaqHours(anyList());
		when(reads.iaqHours(anyList())).thenThrow(new MeasurementReadException(MeasurementReadException.Reason.STORAGE, null));
		var failed = service.read(List.of(next), NOW.plusSeconds(4500));
		assertEquals(IndicativeIaq.Status.REFERENCE_UNAVAILABLE, failed.get("a").status());
		assertEquals(IndicativeIaq.Status.REFERENCE_UNAVAILABLE, service.read(List.of(next), NOW.plusSeconds(4501)).get("a").status());
		verify(reads, times(3)).iaqHours(anyList());
	}

	@Test
	void testNegativeEntriesAndEvictionAreBoundedAndInvalidCurrentRowsReadNoReference() {
		when(reads.iaqHours(anyList())).thenReturn(List.of());
		var service = new ReadIaq(reads);
		for (int page = 0; page < 41; page++) {
			var rows = new ArrayList<Measurement>();
			for (int index = 0; index < 25; index++) rows.add(row("source" + (page * 25 + index), "90"));
			assertTrue(service.read(rows, NOW).values().stream().allMatch(v -> v.status() == IndicativeIaq.Status.INSUFFICIENT_REFERENCE));
		}
		assertEquals(1000, service.cachedReferences());
		verify(reads, times(41)).iaqHours(anyList());
		service.read(List.of(row("source0", "90")), NOW);
		verify(reads, times(42)).iaqHours(anyList());
		service.read(List.of(row("zero", "0"), row("future", "10").toBuilder().measuredAt(NOW.plusSeconds(1)).build(),
				row("unsupported", "10").toBuilder().calculated(AirProperties.builder().version(2).build()).build()), NOW);
		verify(reads, times(42)).iaqHours(anyList());
		var oversized = java.util.stream.IntStream.range(0, 26).mapToObj(index -> row("oversized" + index, "90")).toList();
		assertThrows(IllegalArgumentException.class, () -> service.read(oversized, NOW));
		verify(reads, times(42)).iaqHours(anyList());
	}

	@Test
	void testSimultaneousColdRefreshesDoNotQueueOrCreateAQueryStorm() throws Exception {
		var entered = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		var queries = new AtomicInteger();
		when(reads.iaqHours(anyList())).thenAnswer(call -> {
			queries.incrementAndGet();
			entered.countDown();
			assertTrue(release.await(5, TimeUnit.SECONDS));
			return hours(call.getArgument(0), "100");
		});
		var service = new ReadIaq(reads);
		try (var executor = Executors.newSingleThreadExecutor()) {
			var first = executor.submit(() -> service.read(List.of(row("a", "90")), NOW));
			try {
				assertTrue(entered.await(5, TimeUnit.SECONDS));
				assertEquals(IndicativeIaq.Status.REFERENCE_UNAVAILABLE,
						service.read(List.of(row("a", "90")), NOW).get("a").status());
				assertEquals(1, queries.get());
			} finally {
				release.countDown();
			}
			assertEquals(50, first.get(5, TimeUnit.SECONDS).get("a").index());
			assertEquals(50, service.read(List.of(row("a", "90")), NOW).get("a").index());
			assertEquals(1, queries.get());
		}
	}

	private static List<IaqReference.Hour> hours(List<IaqReference.Window> windows, String value) {
		var result = new ArrayList<IaqReference.Hour>();
		for (var window : windows) for (int hour = 1; hour <= 72; hour++) {
			result.add(new IaqReference.Hour(window.deviceId(), window.end().minusSeconds(hour * 3600L), new BigDecimal(value), 1));
		}
		return result;
	}

	private static Measurement row(String device, String resistance) {
		return new Measurement(device, "same_label", NOW, NOW, BigDecimal.TEN, BigDecimal.TEN,
				BigDecimal.valueOf(1000), BigDecimal.ONE, BigDecimal.ONE,
				AirProperties.builder().version(1).compensatedGasResistance(new BigDecimal(resistance)).build());
	}
}
