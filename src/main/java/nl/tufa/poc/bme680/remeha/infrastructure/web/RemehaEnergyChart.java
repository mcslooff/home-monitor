package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository.Stored;

/** Categorical bars: no inferred period duration, missing-period reconstruction or interpolation. */
public final class RemehaEnergyChart {
	private RemehaEnergyChart() { }

	public record Bar(String x, String left, String y, String height, String title, boolean available, boolean zero) { }
	public record Tick(String position, String label, String detail, String anchor) { }
	public record View(int width, String baseline, List<Bar> bars, List<Tick> values, List<Tick> labels, int numericCount) { }

	public static View create(List<Stored> periods, RemehaEnergySeries series) {
		if (periods.size() > 64) throw new IllegalArgumentException("Energy chart exceeds the existing page budget");
		var numbers = periods.stream().map(p -> series.value(p.sample().period()).value()).filter(java.util.Objects::nonNull).toList();
		int width = Math.max(800, 140 + periods.size() * 20);
		if (numbers.isEmpty()) return new View(width, "230", List.of(), List.of(), List.of(), 0);
		var min = numbers.stream().min(BigDecimal::compareTo).orElseThrow().min(BigDecimal.ZERO);
		var max = numbers.stream().max(BigDecimal::compareTo).orElseThrow().max(BigDecimal.ZERO);
		if (min.compareTo(max) == 0) max = BigDecimal.ONE;
		var span = max.subtract(min);
		double baseline = y(BigDecimal.ZERO, min, span);
		var bars = new ArrayList<Bar>();
		double step = (width - 140.0) / periods.size();
		for (int i = 0; i < periods.size(); i++) {
			var period = periods.get(i).sample().period();
			var field = series.value(period);
			var number = field.value();
			double at = number == null ? baseline : y(number, min, span);
			String display = number == null ? RemehaReadingView.field(field) : number.stripTrailingZeros().toEngineeringString() + " kWh";
			double x = 100 + (i + .5) * step;
			bars.add(new Bar(coordinate(x), coordinate(x - 6), coordinate(Math.min(at, baseline)),
					coordinate(Math.abs(at - baseline)), period.timeStamp().source() + " · " + series.label() + ": " + display,
					number != null, number != null && number.signum() == 0));
		}
		var labels = new ArrayList<Tick>();
		for (int i : periods.size() == 1 ? new int[]{0} : periods.size() == 2 ? new int[]{0, 1} : new int[]{0, periods.size() / 2, periods.size() - 1}) {
			String text = periods.get(i).sample().period().timeStamp().source();
			int separator = text.indexOf('T');
			String date = separator < 0 ? text : text.substring(0, separator);
			String time = separator < 0 ? "" : text.substring(separator + 1);
			if (date.length() > 18) date = date.substring(0, 16) + "…";
			if (time.length() > 18) time = time.substring(0, 16) + "…";
			labels.add(new Tick(coordinate(100 + (i + .5) * step), date, time,
					periods.size() == 1 ? "middle" : i == 0 ? "start" : i == periods.size() - 1 ? "end" : "middle"));
		}
		var ticks = List.of(new Tick("230", label(min), "", "end"),
				new Tick("130", label(min.add(span.divide(BigDecimal.valueOf(2)))), "", "end"),
				new Tick("30", label(max), "", "end"));
		return new View(width, coordinate(baseline), List.copyOf(bars), ticks, List.copyOf(labels), numbers.size());
	}

	private static double y(BigDecimal value, BigDecimal min, BigDecimal span) {
		return 230 - 200 * value.subtract(min).divide(span, MathContext.DECIMAL64).doubleValue();
	}

	private static String coordinate(double value) { return String.format(Locale.ROOT, "%.2f", value); }
	private static String label(BigDecimal value) { return value.round(new MathContext(5)).stripTrailingZeros().toEngineeringString(); }
}
