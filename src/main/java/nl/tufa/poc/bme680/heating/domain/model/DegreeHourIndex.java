package nl.tufa.poc.bme680.heating.domain.model;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Pure arithmetic for explicitly confirmed complete energy intervals. This does not infer interval
 * semantics from stored provider timestamp labels. Confirmation belongs to the source contract.
 */
public final class DegreeHourIndex {
	public static final int MAX_ENERGY_PERIODS = 1024;
	public static final BigDecimal MIN_DEGREE_HOURS = BigDecimal.ONE;
	public static final BigDecimal MIN_MEAN_DIFFERENCE = BigDecimal.ONE;
	private static final MathContext MATH = MathContext.DECIMAL128;
	private static final BigDecimal TWO = BigDecimal.valueOf(2);
	private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);

	private DegreeHourIndex() { }

	public enum PeriodMeaning { UNCONFIRMED, CONFIRMED_INTERVAL_ENERGY_KWH }
	public enum Status { AVAILABLE, PERIOD_MEANING_UNCONFIRMED, NO_MATCHED_ENERGY, INSUFFICIENT_LOAD }

	/** Already revision-resolved, one source/appliance and one granularity; null energy is not zero. */
	public record EnergyPeriod(Instant from, Instant to, BigDecimal kwh) {
		public EnergyPeriod {
			Objects.requireNonNull(from);
			Objects.requireNonNull(to);
			if (!from.isBefore(to)) throw new IllegalArgumentException("Energy interval must have positive duration");
			if (kwh != null && (kwh.precision() > 100 || Math.abs((long) kwh.scale()) > 1000)) {
				throw new IllegalArgumentException("Energy decimal exceeds source contract");
			}
		}
	}

	public record Result(Status status, BigDecimal kwh, BigDecimal degreeHours, Duration covered,
			BigDecimal kwhPerDegreeHour, int matchedPeriods, int excludedEdges, int unusableEnergy, int missingTemperature) { }

	public static Result calculate(AnalysisWindow window, PeriodMeaning meaning, List<EnergyPeriod> periods,
			TemperatureSeries indoor, TemperatureSeries outdoor) {
		Objects.requireNonNull(meaning);
		if (meaning == PeriodMeaning.UNCONFIRMED) {
			return new Result(Status.PERIOD_MEANING_UNCONFIRMED, null, null, Duration.ZERO, null, 0, 0, 0, 0);
		}
		validate(periods);
		var energy = BigDecimal.ZERO;
		var degreeSeconds = BigDecimal.ZERO;
		var covered = Duration.ZERO;
		int matched = 0;
		int edges = 0;
		int unusable = 0;
		int missing = 0;
		for (var period : periods) {
			if (period.from().isBefore(window.from()) || period.to().isAfter(window.to())) {
				edges++;
			} else if (period.kwh() == null || period.kwh().signum() < 0) {
				unusable++;
			} else if (!indoor.covers(period.from(), period.to()) || !outdoor.covers(period.from(), period.to())) {
				missing++;
			} else {
				energy = energy.add(period.kwh(), MATH);
				degreeSeconds = degreeSeconds.add(integrate(period, indoor, outdoor), MATH);
				covered = covered.plus(Duration.between(period.from(), period.to()));
				matched++;
			}
		}
		var load = degreeSeconds.divide(SECONDS_PER_HOUR, MATH);
		var status = matched == 0 ? Status.NO_MATCHED_ENERGY : Status.AVAILABLE;
		if (matched > 0 && (degreeSeconds.compareTo(MIN_DEGREE_HOURS.multiply(SECONDS_PER_HOUR)) < 0
				|| degreeSeconds.compareTo(MIN_MEAN_DIFFERENCE.multiply(TemperatureSeries.seconds(covered), MATH)) < 0)) {
			status = Status.INSUFFICIENT_LOAD;
		}
		return new Result(status, matched == 0 ? null : energy, matched == 0 ? null : load, covered,
				status == Status.AVAILABLE ? energy.divide(load, MATH) : null, matched, edges, unusable, missing);
	}

	private static void validate(List<EnergyPeriod> periods) {
		if (periods.size() > MAX_ENERGY_PERIODS) throw new IllegalArgumentException("Energy period budget exceeded");
		Instant previousEnd = null;
		for (var period : periods) {
			if (previousEnd != null && period.from().isBefore(previousEnd)) {
				throw new IllegalArgumentException("Energy intervals must be ordered, unique and non-overlapping");
			}
			previousEnd = period.to();
		}
	}

	private static BigDecimal integrate(EnergyPeriod period, TemperatureSeries indoor, TemperatureSeries outdoor) {
		var knots = new TreeSet<Instant>();
		knots.add(period.from());
		knots.add(period.to());
		addKnots(knots, indoor, period);
		addKnots(knots, outdoor, period);
		var total = BigDecimal.ZERO;
		Instant previous = null;
		BigDecimal previousDifference = null;
		for (var knot : knots) {
			var difference = indoor.at(knot).subtract(outdoor.at(knot), MATH);
			if (previous != null) {
				total = total.add(positiveArea(previousDifference, difference,
						TemperatureSeries.seconds(Duration.between(previous, knot))), MATH);
			}
			previous = knot;
			previousDifference = difference;
		}
		// Keep K*seconds until after summation so recurring decimal hours do not move exact thresholds.
		return total;
	}

	private static void addKnots(TreeSet<Instant> knots, TemperatureSeries series, EnergyPeriod period) {
		for (int i = series.lowerBound(period.from()); i < series.points().size(); i++) {
			var at = series.points().get(i).at();
			if (!at.isBefore(period.to())) break;
			knots.add(at);
		}
	}

	private static BigDecimal positiveArea(BigDecimal left, BigDecimal right, BigDecimal seconds) {
		if (left.signum() <= 0 && right.signum() <= 0) return BigDecimal.ZERO;
		if (left.signum() >= 0 && right.signum() >= 0) return left.add(right, MATH).multiply(seconds, MATH).divide(TWO, MATH);
		var positive = left.max(right);
		var fraction = positive.divide(left.subtract(right, MATH).abs(), MATH);
		return positive.multiply(seconds, MATH).multiply(fraction, MATH).divide(TWO, MATH);
	}
}
