package nl.tufa.poc.bme680.dashboard.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Read-only Steadman approximations using the BOM vapour-pressure approximation.
 * Bounds are the approved project display policy, not validated physiological limits.
 */
public final class ApparentTemperature {
	private static final BigDecimal HUNDRED = new BigDecimal("100");

	private ApparentTemperature() { }

	public enum Model {
		INDOOR("steadman-indoor-v1", 10, 35),
		OUTDOOR_SHADE("steadman-bom-shade-v1", -10, 40);

		private final String version;
		private final BigDecimal minimum;
		private final BigDecimal maximum;

		Model(String version, int minimum, int maximum) {
			this.version = version;
			this.minimum = BigDecimal.valueOf(minimum);
			this.maximum = BigDecimal.valueOf(maximum);
		}

		public String version() { return version; }
	}

	public enum Status { AVAILABLE, MISSING_INPUT, UNUSABLE_INPUT, OUTSIDE_DISPLAY_RANGE }

	public record Value(Model model, Status status, BigDecimal celsius) {
		public Value {
			Objects.requireNonNull(model);
			Objects.requireNonNull(status);
			if ((status == Status.AVAILABLE) != (celsius != null)) {
				throw new IllegalArgumentException("Only an available indication has a temperature");
			}
		}

		public boolean available() { return status == Status.AVAILABLE; }
	}

	public static Value unavailable(Model model, Status status) {
		return new Value(model, status, null);
	}

	public static Value indoor(BigDecimal temperature, BigDecimal humidity) {
		return evaluate(Model.INDOOR, temperature, humidity, null);
	}

	public static Value outdoorShade(BigDecimal temperature, BigDecimal humidity, BigDecimal wind) {
		return evaluate(Model.OUTDOOR_SHADE, temperature, humidity, wind);
	}

	private static Value evaluate(Model model, BigDecimal temperature, BigDecimal humidity, BigDecimal wind) {
		if (temperature == null || humidity == null || (model == Model.OUTDOOR_SHADE && wind == null)) {
			return unavailable(model, Status.MISSING_INPUT);
		}
		if (humidity.signum() < 0 || humidity.compareTo(HUNDRED) > 0
				|| temperature.compareTo(new BigDecimal("-273.15")) <= 0
				|| (wind != null && wind.signum() < 0)) {
			return unavailable(model, Status.UNUSABLE_INPUT);
		}
		if (temperature.compareTo(model.minimum) < 0 || temperature.compareTo(model.maximum) > 0
				|| (wind != null && wind.compareTo(new BigDecimal("20")) > 0)) {
			return unavailable(model, Status.OUTSIDE_DISPLAY_RANGE);
		}
		// Bounds checked in decimal before conversion. e is in hPa, not kPa.
		double t = temperature.doubleValue();
		double e = humidity.doubleValue() / 100 * 6.105 * Math.exp(17.27 * t / (237.7 + t));
		if (!Double.isFinite(e)) {
			return unavailable(model, Status.UNUSABLE_INPUT);
		}
		BigDecimal vapour = BigDecimal.valueOf(e);
		BigDecimal result = model == Model.INDOOR
				? new BigDecimal("-1.3").add(new BigDecimal("0.92").multiply(temperature))
						.add(new BigDecimal("0.22").multiply(vapour))
				: temperature.add(new BigDecimal("0.33").multiply(vapour))
						.subtract(new BigDecimal("0.70").multiply(wind)).subtract(new BigDecimal("4"));
		return new Value(model, Status.AVAILABLE, result);
	}
}
