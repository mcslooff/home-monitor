package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.RemehaSnapshotFixtures;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotWindow;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure.Reason;

class RemehaSnapshotCodecTest {
	private static final Instant NOW = Instant.parse("2026-12-29T12:00:00.123456789Z");
	private final RemehaSnapshotCodec codec = new RemehaSnapshotCodec();

	@Test
	void testTypedSnapshotRoundTripPreservesAllKnownFieldsAndNanoseconds() {
		var snapshot = RemehaSnapshotFixtures.snapshot(NOW);
		byte[] encoded = codec.encode(snapshot);
		var decoded = codec.decode(snapshot.sourceId(), NOW, 1, encoded);
		assertArrayEquals(encoded, codec.encode(decoded));
		assertEquals(snapshot.dashboard().collectedAt(), decoded.dashboard().collectedAt());
		assertEquals(0, snapshot.dashboard().appliances().getFirst().waterPressure().value()
				.compareTo(decoded.dashboard().appliances().getFirst().waterPressure().value()));
	}

	@Test
	void testCanonicalEncodingIgnoresDecimalScaleAndCapabilityMapOrder() {
		var first = RemehaSnapshotFixtures.json("""
				{"appliances":[{"applianceId":"fixture","waterPressure":1.2300,"capabilityZ":true,"capabilityA":false}]}
				""", NOW);
		var second = RemehaSnapshotFixtures.json("""
				{"appliances":[{"capabilityA":false,"waterPressure":1.23,"applianceId":"fixture","capabilityZ":true}]}
				""", NOW);
		assertArrayEquals(codec.encode(first), codec.encode(second));
	}

	@Test
	void testCorruptOrUnknownStorageEnvelopeNeverReturnsAHealthyEmptySnapshot() {
		var bytes = codec.encode(RemehaSnapshotFixtures.snapshot(NOW));
		for (int version : new int[]{0, 2}) {
			var failure = assertThrows(RemehaSnapshotFailure.class, () -> codec.decode("fixture-source", NOW, version, bytes));
			assertEquals(Reason.CORRUPT, failure.reason());
			assertNull(failure.getCause());
		}
		assertEquals(Reason.CORRUPT, assertThrows(RemehaSnapshotFailure.class,
				() -> codec.decode("fixture-source", NOW.plusNanos(1), 1, bytes)).reason());
		byte[] trailing = (new String(bytes, java.nio.charset.StandardCharsets.UTF_8) + " {}")
				.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		assertEquals(Reason.CORRUPT, assertThrows(RemehaSnapshotFailure.class,
				() -> codec.decode("fixture-source", NOW, 1, trailing)).reason());
	}

	@Test
	void testWindowAndContinuationHaveExplicitCollectionTimeBounds() {
		assertThrows(IllegalArgumentException.class, () -> new RemehaSnapshotWindow("fixture", NOW, NOW, null, 1));
		assertThrows(IllegalArgumentException.class, () -> new RemehaSnapshotWindow("fixture", NOW,
				NOW.plus(Duration.ofDays(32)), null, 1));
		assertThrows(IllegalArgumentException.class, () -> new RemehaSnapshotWindow("fixture", NOW,
				NOW.plusSeconds(1), null, 21));
		assertThrows(IllegalArgumentException.class, () -> new RemehaSnapshotWindow("fixture", NOW,
				NOW.plusSeconds(1), NOW.minusNanos(1), 1));
		var snapshot = RemehaSnapshotFixtures.snapshot(NOW);
		var page = new RemehaSnapshotPage(java.util.List.of(snapshot), NOW);
		assertTrue(page.hasMore());
		assertFalse(new RemehaSnapshotPage(java.util.List.of(), null).hasMore());
		assertThrows(IllegalArgumentException.class, () -> new RemehaSnapshotPage(java.util.List.of(), NOW));
	}
}
