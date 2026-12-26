package nl.tufa.poc.bme680.measurement.domain.model;

import java.math.BigDecimal;

import lombok.Builder;

/**
 * Versioned indicative moist-air estimates, not a heat-safety assessment.
 * ASHRAE 2017 ch. 1 eq. 5/6, 20, 30, 33/35; saturation uses ice below the triple point.
 * Input envelope: -40..60 C, 0..100% RH and 300..1100 hPa station pressure.
 */
@Builder
public record AirProperties(BigDecimal wetBulb, BigDecimal dewPoint, BigDecimal enthalpy,
		BigDecimal absoluteHumidity, BigDecimal vaporPressureDeficit, BigDecimal humidex,
		BigDecimal wbgtShade, BigDecimal saturationDegree, BigDecimal compensatedGasResistance, Integer version) {
	public static final int CALCULATION_VERSION = 1;
	private static final double MOLECULAR_RATIO = 0.621945;
	private static final double WATER_VAPOR_GAS_CONSTANT = 461.52;
	private static final double SOLVER_MINIMUM = -100;

	public static AirProperties from(Measurement row) {
		double temperature = row.temperature().doubleValue();
		double relativeHumidity = row.humidity().doubleValue() / 100;
		double pressure = row.airPressure().doubleValue() * 100; // hPa -> Pa, actual station pressure.
		if (!Double.isFinite(temperature) || temperature < -40 || temperature > 60
				|| !Double.isFinite(relativeHumidity) || relativeHumidity < 0 || relativeHumidity > 1
				|| !Double.isFinite(pressure) || pressure < 30000 || pressure > 110000) {
			return builder().version(CALCULATION_VERSION).build();
		}
		double saturatedVapor = saturationPressure(temperature);
		double vapor = relativeHumidity * saturatedVapor;
		if (saturatedVapor >= pressure) {
			return builder().version(CALCULATION_VERSION).build();
		}
		double ratio = humidityRatio(vapor, pressure);
		double saturatedRatio = humidityRatio(saturatedVapor, pressure);
		var wetBulb = wetBulb(temperature, ratio, pressure);
		double absoluteHumidity = 1000 * vapor / (WATER_VAPOR_GAS_CONSTANT * (temperature + 273.15));
		var result = builder()
				.version(CALCULATION_VERSION)
				.dewPoint(dewPoint(temperature, vapor))
				.absoluteHumidity(decimal(absoluteHumidity))
				.compensatedGasResistance(row.gasResistance().multiply(BigDecimal.valueOf(Math.exp(0.03 * absoluteHumidity))))
				.vaporPressureDeficit(decimal((saturatedVapor - vapor) / 1000))
				.humidex(decimal(temperature + (5.0 / 9) * (vapor / 100 - 10)))
				.wetBulb(wetBulb)
				.enthalpy(decimal(1.006 * temperature + ratio * (2501 + 1.86 * temperature)))
				.saturationDegree(decimal(100 * ratio / saturatedRatio))
				.wbgtShade(wetBulb == null ? null : decimal(0.7 * wetBulb.doubleValue() + 0.3 * temperature));
		return result.build();
	}

	/** Database scale; compensation was calculated from unrounded AH before this step. */
	public AirProperties stored() {
		return new AirProperties(scale(wetBulb), scale(dewPoint), scale(enthalpy), scale(absoluteHumidity),
				scale(vaporPressureDeficit), scale(humidex), scale(wbgtShade), scale(saturationDegree),
				scale(compensatedGasResistance), version);
	}

	private static BigDecimal scale(BigDecimal value) {
		return value == null ? null : value.setScale(6, java.math.RoundingMode.HALF_EVEN);
	}

	private static BigDecimal dewPoint(double temperature, double vapor) {
		// At zero vapor pressure no finite dew point exists. Do not invent a humidity floor.
		if (vapor < saturationPressure(SOLVER_MINIMUM)) {
			return null;
		}
		double lower = SOLVER_MINIMUM;
		double upper = temperature;
		for (int iteration = 0; iteration < 64; iteration++) {
			double middle = (lower + upper) / 2;
			if (saturationPressure(middle) > vapor) {
				upper = middle;
			} else {
				lower = middle;
			}
		}
		return decimal((lower + upper) / 2);
	}

	private static BigDecimal wetBulb(double temperature, double ratio, double pressure) {
		double lower = SOLVER_MINIMUM;
		double upper = temperature;
		for (int iteration = 0; iteration < 64; iteration++) {
			double middle = (lower + upper) / 2;
			if (wetBulbRatio(temperature, middle, pressure) > ratio) {
				upper = middle;
			} else {
				lower = middle;
			}
		}
		double result = (lower + upper) / 2;
		// The liquid/ice energy equations can be discontinuous at freezing: no false converged value.
		return Math.abs(wetBulbRatio(temperature, result, pressure) - ratio) <= 1e-8 ? decimal(result) : null;
	}

	private static double wetBulbRatio(double dry, double wet, double pressure) {
		double saturated = humidityRatio(saturationPressure(wet), pressure);
		if (wet >= 0) {
			return ((2501 - 2.326 * wet) * saturated - 1.006 * (dry - wet))
					/ (2501 + 1.86 * dry - 4.186 * wet);
		}
		return ((2830 - 0.24 * wet) * saturated - 1.006 * (dry - wet))
				/ (2830 + 1.86 * dry - 2.1 * wet);
	}

	private static double humidityRatio(double vapor, double pressure) {
		return MOLECULAR_RATIO * vapor / (pressure - vapor);
	}

	private static double saturationPressure(double celsius) {
		double kelvin = celsius + 273.15;
		double logPressure;
		if (celsius <= 0.01) {
			logPressure = -5674.5359 / kelvin + 6.3925247 - 0.009677843 * kelvin
					+ 6.2215701e-7 * kelvin * kelvin + 2.0747825e-9 * Math.pow(kelvin, 3)
					- 9.484024e-13 * Math.pow(kelvin, 4) + 4.1635019 * Math.log(kelvin);
		} else {
			logPressure = -5800.2206 / kelvin + 1.3914993 - 0.048640239 * kelvin
					+ 4.1764768e-5 * kelvin * kelvin - 1.4452093e-8 * Math.pow(kelvin, 3)
					+ 6.5459673 * Math.log(kelvin);
		}
		return Math.exp(logPressure);
	}

	private static BigDecimal decimal(double value) {
		return Double.isFinite(value) ? BigDecimal.valueOf(value) : null;
	}
}
