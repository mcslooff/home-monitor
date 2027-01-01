package nl.tufa.poc.bme680.heating.infrastructure.web;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import nl.tufa.poc.bme680.heating.application.ReadHeatingAnalysis;
import nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow;
import nl.tufa.poc.bme680.heating.domain.model.DegreeHourIndex;
import nl.tufa.poc.bme680.heating.domain.model.NetCooling;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Status;

/** Human-facing copy, local times and graph coordinates. All calculations use the original domain values. */
public record HeatingView(String period, String roomLabel, boolean hasRoomSelection, boolean selectionKnown, String selectionNotice,
		Card consumption, Card index, String coverage, String exclusions, List<Panel> energyPanels,
		List<Panel> temperatures, Panel cooling) {
	private static final MathContext MATH = MathContext.DECIMAL128;
	public record Card(String label, String value, String unit, String explanation) { }
	public record Row(String from, String to, List<String> values, String coverage) {
		public Row { values = List.copyOf(values); }
	}
	public record Dot(String x, String y) { }
	public record Range(String x, String width, String top, String height, boolean gap) { }
	public record Tick(String date, String time) { }
	public record Panel(String id, String label, String unit, String status, String resolution, String coverage,
			String from, String to, List<String> columns, List<Row> rows, boolean raw,
			List<String> lines, List<Dot> dots, List<Range> ranges, List<String> axis, List<Tick> ticks, String zeroY) {
		public boolean hasValues() { return !lines.isEmpty() || !dots.isEmpty() || !ranges.isEmpty(); }
	}

	public static HeatingView from(ReadHeatingAnalysis.Report report) {
		var bounds = new ArrayList<BigDecimal>();
		for (var source : List.of(report.room(), report.outdoor(), report.extra())) {
			for (var bucket : source.overview().buckets()) {
				if (bucket.minimum() != null) { bounds.add(bucket.minimum()); bounds.add(bucket.maximum()); }
			}
		}
		var scale = scale(bounds, false);
		var temperatures = new ArrayList<Panel>();
		if (report.selection() != null) temperatures.add(temperature("room", report.room(), report.window(), scale));
		temperatures.add(temperature("outdoor", report.outdoor(), report.window(), scale));
		if (report.sensor() != null) temperatures.add(temperature("extra", report.extra(), report.window(), scale));
		var result = report.energy().total();
		String coverage = coverage(result.covered(), Duration.between(report.window().from(), report.window().to()));
		String explanation = energyExplanation(report);
		return new HeatingView(HeatingTimes.display(report.window().from()) + " – " + HeatingTimes.display(report.window().to()),
				report.room().label(), report.selection() != null, report.selectionKnown(), selectionNotice(report),
				new Card("Cv-verbruik over bruikbare uren", number(result.kwh(), 2, true), "kWh", explanation),
				new Card("Verbruik per graaduur", number(result.kwhPerDegreeHour(), 3, true), "kWh/(K·uur)",
						result.status() == DegreeHourIndex.Status.INSUFFICIENT_LOAD
								? "Het temperatuurverschil of de bruikbare meetperiode is te klein voor deze vergelijking."
								: result.status() == DegreeHourIndex.Status.AVAILABLE ? ""
								: "Voor deze vergelijking zijn verbruik en temperatuurmetingen over dezelfde uren nodig."),
				coverage, exclusions(report), report.energy().bins().isEmpty() ? List.of() : List.of(energy(report, false), energy(report, true)),
				List.copyOf(temperatures), cooling(report));
	}

	private static String selectionNotice(ReadHeatingAnalysis.Report report) {
		if (report.selection() != null && report.selectionKnown()) return "";
		if (report.room().status() == Status.STORAGE) return "De thermostaatgegevens zijn tijdelijk niet beschikbaar. De beschikbare buitenmetingen staan hieronder.";
		if (report.room().status() == Status.ROW_LIMIT || report.room().status() == Status.BYTE_LIMIT) {
			return "Deze periode bevat te veel metingen voor één analyse. Kies een kortere periode.";
		}
		if (report.room().status() == Status.EMPTY) return "Er zijn geen thermostaatmetingen in deze periode. Kies een andere periode. De beschikbare buitenmetingen staan hieronder.";
		return report.selection() == null ? "Kies een ruimte om je cv-verbruik en de afkoeling te bekijken. De beschikbare buitenmetingen staan hieronder."
				: "Voor de gekozen ruimte zijn in deze periode geen bruikbare metingen gevonden. Kies een andere periode of ruimte.";
	}

	private static String energyExplanation(ReadHeatingAnalysis.Report report) {
		if (report.selection() == null) return "Kies eerst een ruimte.";
		if (report.energyReadStatus() != Status.AVAILABLE) return sourceStatus(report.energyReadStatus(), "cv-verbruiksgegevens");
		return switch (report.energyStatus()) {
			case AVAILABLE -> "Alleen uren met voldoende temperatuurmetingen tellen mee.";
			case NO_MATCHED_ENERGY -> "Er zijn te weinig gezamenlijke verbruiks- en temperatuurgegevens voor deze periode.";
			case INSUFFICIENT_LOAD -> "De bruikbare energie is bekend, maar het temperatuurverschil is te klein voor een index.";
			case PERIOD_MEANING_UNCONFIRMED -> "De verbruiksgegevens kunnen nog niet betrouwbaar over uren worden verdeeld.";
		};
	}

	private static String exclusions(ReadHeatingAnalysis.Report report) {
		var total = report.energy().total();
		var parts = new ArrayList<String>();
		if (total.missingTemperature() > 0) parts.add(total.missingTemperature() + " uurperioden met ontbrekende temperatuurmetingen");
		if (total.unusableEnergy() > 0) parts.add(total.unusableEnergy() + " uurperioden zonder bruikbaar verbruik");
		if (total.excludedEdges() > 0) parts.add(total.excludedEdges() + " uurperioden die deels buiten je keuze vallen");
		String text = parts.isEmpty() ? "" : "Niet gebruikt: " + String.join("; ", parts) + ".";
		if (report.pendingEnergyPeriods() > 0) text += " Voor " + report.pendingEnergyPeriods() + " uurperioden wachten we op verbruik dat na afloop is opgehaald.";
		return text;
	}

	private static Panel energy(ReadHeatingAnalysis.Report report, boolean index) {
		var values = report.energy().bins().stream().map(bin -> index ? bin.result().kwhPerDegreeHour() : bin.result().kwh())
				.filter(Objects::nonNull).toList();
		var scale = scale(values, true);
		var ranges = new ArrayList<Range>();
		var rows = new ArrayList<Row>();
		int precision = index ? 3 : 2;
		for (var bin : report.energy().bins()) {
			var result = bin.result();
			var value = index ? result.kwhPerDegreeHour() : result.kwh();
			String coverage = result.matchedPeriods() == 0 ? unavailable(result)
					: duration(result.covered()) + " gebruikt" + (bin.gap() ? "; gegevens ontbreken" : "");
			if (index && result.status() == DegreeHourIndex.Status.INSUFFICIENT_LOAD) coverage = "Te weinig temperatuurverschil voor een vergelijking";
			rows.add(new Row(HeatingTimes.display(bin.from()), HeatingTimes.display(bin.to()),
					List.of(number(value, precision, true)), coverage));
			if (value != null) ranges.add(range(report.window(), bin.from(), bin.to(), scale, BigDecimal.ZERO, value, bin.gap()));
		}
		String title = index ? "Verbruik per graaduur" : "Cv-verbruik";
		return panel(index ? "energy-index" : "energy", title, index ? "kWh/(K·uur)" : "kWh",
				report.energyReadStatus() == Status.AVAILABLE && !values.isEmpty() ? "" : energyExplanation(report),
				report.energy().bins().stream().allMatch(bin -> periodCount(bin.result()) == 1) ? "Per uur" : "Per groep uurperioden",
				"", report.window(), List.of(title), rows, false, List.of(), List.of(), ranges, scale, null);
	}

	private static String unavailable(DegreeHourIndex.Result result) {
		if (result.excludedEdges() > 0) return "Uur valt gedeeltelijk buiten de gekozen periode";
		if (result.unusableEnergy() > 0) return "Verbruik ontbreekt of is nog niet bruikbaar";
		if (result.missingTemperature() > 0) return "Temperatuurmetingen ontbreken";
		return "Geen bruikbare gegevens";
	}

	private static int periodCount(DegreeHourIndex.Result result) {
		return result.matchedPeriods() + result.excludedEdges() + result.unusableEnergy() + result.missingTemperature();
	}

	private static Panel temperature(String id, ReadHeatingAnalysis.Series series, AnalysisWindow window, BigDecimal[] scale) {
		var overview = series.overview();
		var rows = new ArrayList<Row>();
		var dots = new ArrayList<Dot>();
		var ranges = new ArrayList<Range>();
		var lines = new ArrayList<String>();
		var line = new ArrayList<String>();
		boolean raw = overview.resolution().isZero();
		for (var bucket : overview.buckets()) {
			var values = raw ? List.of(number(bucket.minimum(), 1, false))
					: List.of(number(bucket.minimum(), 1, false), number(bucket.maximum(), 1, false));
			String note = bucket.usable() == 0 ? "Geen temperatuurmeting"
					: raw ? "Gemeten" : bucket.usable() + " metingen";
			if (bucket.gapWithin()) note += "; gegevens ontbreken";
			rows.add(new Row(HeatingTimes.display(bucket.from()), HeatingTimes.display(bucket.to()), values, note));
			if (bucket.minimum() == null) { flush(lines, line); continue; }
			if (!raw) ranges.add(range(window, bucket.from(), bucket.to(), scale, bucket.minimum(), bucket.maximum(), bucket.gapWithin()));
			else {
				if (bucket.gapBefore()) flush(lines, line);
				var dot = new Dot(x(window, bucket.first()), y(scale, bucket.minimum()));
				dots.add(dot);
				line.add(dot.x() + "," + dot.y());
			}
		}
		flush(lines, line);
		boolean full = window.from().equals(overview.first()) && window.to().equals(overview.last());
		String coverage = overview.first() == null || full ? "" : "Metingen van " + HeatingTimes.display(overview.first())
				+ " tot " + HeatingTimes.display(overview.last()) + ".";
		if (overview.gaps() > 0) coverage += " Er ontbreken metingen.";
		String resolution = raw ? "" : "Laagste en hoogste temperatuur per tijdvak van ongeveer " + duration(overview.resolution());
		return panel(id, series.label(), "°C", overview.usablePoints() == 0
						? sourceStatus(series.status(), "temperatuurmetingen") : "", resolution, coverage, window,
				raw ? List.of("Temperatuur") : List.of("Laagste temperatuur", "Hoogste temperatuur"),
				rows, raw, lines, dots, ranges, scale, null);
	}

	private static Panel cooling(ReadHeatingAnalysis.Report report) {
		var values = report.cooling().stream().map(NetCooling.Rate::celsiusPerHour).filter(Objects::nonNull).toList();
		var scale = scale(values, true);
		var rows = new ArrayList<Row>();
		var dots = new ArrayList<Dot>();
		for (var rate : report.cooling()) {
			rows.add(new Row(HeatingTimes.display(rate.from()), HeatingTimes.display(rate.to()),
					List.of(rate(rate.celsiusPerHour())), switch (rate.status()) {
						case AVAILABLE -> "Berekend over dit tijdvak";
						case GAP -> "Er ontbreken temperatuurmetingen";
						case INSUFFICIENT_POINTS, INSUFFICIENT_SPAN -> "Te weinig metingen verspreid over dit tijdvak";
					}));
			if (rate.celsiusPerHour() != null) {
				var middle = rate.from().plus(Duration.between(rate.from(), rate.to()).dividedBy(2));
				dots.add(new Dot(x(report.window(), middle), y(scale, rate.celsiusPerHour())));
			}
		}
		return panel("cooling", "Temperatuurtrend", "°C/uur", values.isEmpty()
						? "Er zijn nog te weinig temperatuurmetingen om de verandering te berekenen." : "",
				"Berekend over vensters van twee uur", "", report.window(), List.of("Temperatuurverandering"),
				rows, false, List.of(), dots, List.of(), scale, y(scale, BigDecimal.ZERO));
	}

	private static Panel panel(String id, String label, String unit, String status, String resolution, String coverage,
			AnalysisWindow window, List<String> columns, List<Row> rows, boolean raw, List<String> lines,
			List<Dot> dots, List<Range> ranges, BigDecimal[] scale, String zeroY) {
		var axis = new ArrayList<String>();
		for (int i = 0; i <= 4; i++) axis.add(axisNumber(scale[1].subtract(scale[1].subtract(scale[0]).multiply(BigDecimal.valueOf(i)).divide(BigDecimal.valueOf(4), MATH)),
				scale, unit.equals("kWh/(K·uur)") ? 3 : 1));
		var ticks = new ArrayList<Tick>();
		for (int i = 0; i <= 4; i++) {
			var time = window.from().plusNanos(Duration.between(window.from(), window.to()).toNanos() * i / 4);
			ticks.add(new Tick(HeatingTimes.date(time), HeatingTimes.clock(time)));
		}
		return new Panel(id, label, unit, status, resolution, coverage, window.from().toString(), window.to().toString(),
				List.copyOf(columns), List.copyOf(rows), raw, List.copyOf(lines), List.copyOf(dots), List.copyOf(ranges), List.copyOf(axis), List.copyOf(ticks), zeroY);
	}

	private static String sourceStatus(Status status, String subject) {
		return switch (status) {
			case AVAILABLE, EMPTY -> "Er zijn geen bruikbare " + subject + " voor deze periode.";
			case ROW_LIMIT, BYTE_LIMIT -> "Er zijn te veel gegevens voor één analyse. Kies een kortere periode.";
			case STORAGE -> "Deze gegevens zijn tijdelijk niet beschikbaar. Probeer het later opnieuw.";
			case INVALID_PERIOD -> "Deze verbruiksgegevens kunnen niet per uur worden ingedeeld.";
		};
	}

	private static Range range(AnalysisWindow window, Instant from, Instant to, BigDecimal[] scale,
			BigDecimal minimum, BigDecimal maximum, boolean gap) {
		return new Range(x(window, from), coordinate(Math.max(1, Double.parseDouble(x(window, to)) - Double.parseDouble(x(window, from)))),
				y(scale, maximum), coordinate(Math.max(1, Double.parseDouble(y(scale, minimum)) - Double.parseDouble(y(scale, maximum)))), gap);
	}

	private static BigDecimal[] scale(List<BigDecimal> values, boolean zero) {
		var low = values.stream().min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
		var high = values.stream().max(BigDecimal::compareTo).orElse(BigDecimal.ONE);
		if (zero) { low = low.min(BigDecimal.ZERO); high = high.max(BigDecimal.ZERO); }
		if (low.compareTo(high) == 0) { low = low.subtract(BigDecimal.ONE); high = high.add(BigDecimal.ONE); }
		return new BigDecimal[]{low, high};
	}

	private static String x(AnalysisWindow window, Instant at) {
		return coordinate(1000.0 * Duration.between(window.from(), at).toNanos() / Duration.between(window.from(), window.to()).toNanos());
	}
	private static String y(BigDecimal[] scale, BigDecimal value) {
		return coordinate(200 - 200 * value.subtract(scale[0]).divide(scale[1].subtract(scale[0]), MATH).doubleValue());
	}
	private static String coordinate(double value) {
		if (!Double.isFinite(value)) throw new IllegalArgumentException("Invalid graph coordinate");
		return String.format(Locale.ROOT, "%.3f", value);
	}

	private static String number(BigDecimal value, int decimals, boolean distinguishZero) {
		if (value == null) return "—";
		var rounded = value.setScale(decimals, RoundingMode.HALF_EVEN);
		if (distinguishZero && value.signum() != 0 && rounded.signum() == 0) {
			return "<" + BigDecimal.ONE.movePointLeft(decimals).toPlainString().replace('.', ',');
		}
		if (rounded.precision() - rounded.scale() > 8) return value.round(new MathContext(4)).toEngineeringString().replace('.', ',');
		return (rounded.signum() == 0 ? BigDecimal.ZERO.setScale(decimals) : rounded).toPlainString().replace('.', ',');
	}

	private static String rate(BigDecimal value) {
		if (value == null) return "—";
		if (value.signum() == 0) return "0,0 · stabiel";
		String direction = value.signum() > 0 ? " · afkoeling" : " · opwarming";
		if (value.abs().setScale(1, RoundingMode.HALF_EVEN).signum() == 0) return "minder dan 0,1" + direction;
		return (value.signum() > 0 ? "+" : "−") + number(value.abs(), 1, false) + direction;
	}

	private static String axisNumber(BigDecimal value, BigDecimal[] scale, int minimumDecimals) {
		var step = scale[1].subtract(scale[0]).divide(BigDecimal.valueOf(4), MATH);
		int decimals = minimumDecimals;
		while (decimals < 6 && step.setScale(decimals, RoundingMode.HALF_EVEN).signum() == 0) decimals++;
		if (step.abs().compareTo(new BigDecimal("0.000001")) < 0 && value.signum() != 0) {
			return value.round(new MathContext(3)).toEngineeringString().replace('.', ',');
		}
		return number(value, decimals, false);
	}

	private static String coverage(Duration covered, Duration chosen) {
		if (covered.toSeconds() % 3600 == 0 && chosen.toSeconds() % 3600 == 0 && chosen.toSeconds() >= 3600) {
			return covered.toHours() + " van " + chosen.toHours() + " uur gebruikt";
		}
		return duration(covered) + " van " + duration(chosen) + " gebruikt";
	}
	private static String duration(Duration duration) {
		if (duration.isZero()) return "0 minuten";
		long minutes = (duration.toSeconds() + 59) / 60;
		if (minutes == 0) return "minder dan 1 minuut";
		long hours = minutes / 60;
		long rest = minutes % 60;
		return hours == 0 ? minutes + " minuten" : hours + " uur" + (rest == 0 ? "" : " en " + rest + " minuten");
	}
	private static void flush(List<String> lines, List<String> line) { if (line.size() > 1) lines.add(String.join(" ", line)); line.clear(); }
}
