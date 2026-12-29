package nl.tufa.poc.bme680.remeha.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Collection-time window [from,to), newest first; continuation is exclusive, never OFFSET-based. */
public record RemehaSnapshotWindow(String sourceId, Instant from, Instant to, Instant before, int limit) {
	public static final int MAX_PAGE_SIZE = 20;
	public static final Duration MAX_WINDOW = Duration.ofDays(31);

	public RemehaSnapshotWindow {
		RemehaSnapshot.requireSourceId(sourceId);
		Objects.requireNonNull(from);
		Objects.requireNonNull(to);
		if (!from.isBefore(to) || Duration.between(from, to).compareTo(MAX_WINDOW) > 0
				|| limit < 1 || limit > MAX_PAGE_SIZE
				|| before != null && (before.isBefore(from) || before.isAfter(to))) {
			throw new IllegalArgumentException("Invalid bounded Remeha history window");
		}
	}

	public Instant upperExclusive() {
		return before == null ? to : before;
	}
}
