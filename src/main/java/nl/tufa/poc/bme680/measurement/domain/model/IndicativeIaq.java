package nl.tufa.poc.bme680.measurement.domain.model;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/** Approved relative product heuristic v1, explicitly unrelated to Bosch BSEC or health thresholds. */
public final class IndicativeIaq {
	public static final int MODEL_VERSION = 1;
	public static final int COMPENSATION_VERSION = 1;
	private static final BigDecimal MAXIMUM = BigDecimal.valueOf(500);

	private IndicativeIaq() { }

	public enum Status {
		AVAILABLE, FUTURE_MEASUREMENT, MISSING_COMPENSATION, UNSUPPORTED_VERSION,
		INVALID_RESISTANCE, INSUFFICIENT_REFERENCE, REFERENCE_UNAVAILABLE
	}

	public record Value(Status status, Integer index, BigDecimal resistance, BigDecimal ratio, IaqReference reference) {
		public boolean available() { return status == Status.AVAILABLE; }
	}

	public static Status currentStatus(AirProperties stored, boolean future) {
		if (future) return Status.FUTURE_MEASUREMENT;
		if (stored == null || stored.version() == null) return Status.MISSING_COMPENSATION;
		if (stored.version() != COMPENSATION_VERSION) return Status.UNSUPPORTED_VERSION;
		if (stored.compensatedGasResistance() == null) return Status.MISSING_COMPENSATION;
		if (stored.compensatedGasResistance().signum() <= 0) return Status.INVALID_RESISTANCE;
		return Status.AVAILABLE;
	}

	public static Value evaluate(AirProperties stored, boolean future, IaqReference reference, boolean readFailed) {
		Status status = currentStatus(stored, future);
		BigDecimal resistance = stored == null ? null : stored.compensatedGasResistance();
		if (status != Status.AVAILABLE) return new Value(status, null, resistance, null, null);
		if (readFailed) return new Value(Status.REFERENCE_UNAVAILABLE, null, resistance, null, null);
		if (reference == null || !reference.available()) {
			return new Value(Status.INSUFFICIENT_REFERENCE, null, resistance, null, reference);
		}
		BigDecimal scaledResistance = resistance.multiply(BigDecimal.valueOf(reference.selectedCount()));
		BigDecimal ratio = scaledResistance.divide(reference.selectedSum(), MathContext.DECIMAL128);
		// 500 * max(0, 1 - R/B), rounded once from the exact rational expression.
		int index = reference.selectedSum().subtract(scaledResistance).max(BigDecimal.ZERO)
				.multiply(MAXIMUM).divide(reference.selectedSum(), 0, RoundingMode.HALF_EVEN).intValueExact();
		return new Value(Status.AVAILABLE, index, resistance, ratio, reference);
	}
}
