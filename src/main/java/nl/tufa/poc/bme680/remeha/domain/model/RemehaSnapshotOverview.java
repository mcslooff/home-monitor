package nl.tufa.poc.bme680.remeha.domain.model;

import java.util.List;
import java.util.Objects;

public record RemehaSnapshotOverview(Status status, List<RemehaSnapshot> snapshots) {
	public enum Status { COMPLETE, ROW_LIMIT, BYTE_LIMIT }

	public RemehaSnapshotOverview {
		Objects.requireNonNull(status);
		snapshots = List.copyOf(snapshots);
		if (snapshots.size() > RemehaOverviewWindow.MAX_SNAPSHOTS
				|| status != Status.COMPLETE && !snapshots.isEmpty()) {
			throw new IllegalArgumentException("An overview must be complete or unavailable");
		}
	}
}
