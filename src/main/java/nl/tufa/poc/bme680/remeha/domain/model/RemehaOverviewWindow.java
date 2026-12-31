package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Instant;

/** Separate, fixed budget for an exact overview, never a partial or sampled one. */
public record RemehaOverviewWindow(String sourceId, Instant from, Instant to) {
	public static final int MAX_SNAPSHOTS = 1536;
	public static final int MAX_BYTES = 8 * 1024 * 1024;

	public RemehaOverviewWindow {
		new RemehaSnapshotWindow(sourceId, from, to, null, 20);
	}
}
