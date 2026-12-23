package nl.tufa.poc.bme680.dashboard.application;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import lombok.Getter;

/** Known, recoverable filter problems only; never wrap persistence or unexpected failures. */
@Getter
public class HistoryFilterException extends IllegalArgumentException {
	public enum Problem {
		REQUIRED, ISO_OFFSET, AMSTERDAM_OFFSET, WHOLE_SECONDS, STORAGE_RANGE, ORDER,
		WINDOW_LENGTH, METRIC, PERIOD, RANGE, MIXED_WINDOW, POINT_LIMIT, SAMPLE_LIMIT
	}

	private final Map<String, Problem> problems;
	private final Instant from;
	private final Instant to;

	public HistoryFilterException(String field, Problem problem) {
		this(Map.of(field, problem), null, null);
	}

	public HistoryFilterException(Map<String, Problem> problems, Instant from, Instant to) {
		super("Invalid historical filter selection");
		if (problems == null || problems.isEmpty()
				|| !Set.of("from", "to", "metric", "period", "range").containsAll(problems.keySet())
				|| (from == null) != (to == null)) {
			throw new IllegalArgumentException("Invalid filter problem description");
		}
		this.problems = Map.copyOf(problems);
		this.from = from;
		this.to = to;
	}
}
