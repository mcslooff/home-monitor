package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Instant;
import java.util.List;

public record RemehaSnapshotPage(List<RemehaSnapshot> snapshots, Instant nextBefore) {
	public RemehaSnapshotPage {
		snapshots = List.copyOf(snapshots);
		if (nextBefore != null && (snapshots.isEmpty()
				|| !nextBefore.equals(snapshots.getLast().dashboard().collectedAt()))) {
			throw new IllegalArgumentException("Invalid Remeha history continuation");
		}
	}

	public boolean hasMore() {
		return nextBefore != null;
	}
}
