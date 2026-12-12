package nl.tufa.poc.bme680.measurement.domain.model;

import java.time.Instant;
import java.util.Objects;

/** Ascending keyset position, bound to the complete source/window selection. */
public record MeasurementHistoryCursor(MeasurementWindow window, Instant after) {
	public MeasurementHistoryCursor {
		Objects.requireNonNull(window, "window");
		Objects.requireNonNull(after, "after");
		if (after.getNano() != 0 || after.isBefore(window.from()) || !after.isBefore(window.to())) {
			throw new IllegalArgumentException("Invalid measurement history cursor");
		}
	}
}
