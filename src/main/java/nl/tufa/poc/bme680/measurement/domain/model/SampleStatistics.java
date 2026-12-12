package nl.tufa.poc.bme680.measurement.domain.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Sum is internal exact arithmetic, not a sensor consumption total. */
public record SampleStatistics(long count, BigDecimal minimum, BigDecimal maximum, BigDecimal sum) {
	public SampleStatistics {
		Objects.requireNonNull(sum, "sum");
		if (count < 0 || count == 0 && (minimum != null || maximum != null || sum.signum() != 0)
				|| count > 0 && (minimum == null || maximum == null || minimum.compareTo(maximum) > 0)) {
			throw new IllegalArgumentException("Invalid sample statistics");
		}
	}

	public static SampleStatistics empty() {
		return new SampleStatistics(0, null, null, BigDecimal.ZERO);
	}

	public BigDecimal average() {
		return count == 0 ? null : sum.divide(BigDecimal.valueOf(count), 6, RoundingMode.HALF_EVEN);
	}

	public SampleStatistics combine(SampleStatistics other) {
		if (count == 0) {
			return other;
		}
		if (other.count == 0) {
			return this;
		}
		return new SampleStatistics(Math.addExact(count, other.count), minimum.min(other.minimum),
				maximum.max(other.maximum), sum.add(other.sum));
	}
}
