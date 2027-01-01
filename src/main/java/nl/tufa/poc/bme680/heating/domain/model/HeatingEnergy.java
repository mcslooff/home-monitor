package nl.tufa.poc.bme680.heating.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Owner-confirmed contract: DAILY interval totals, labelled at the start in Europe/Amsterdam. */
public final class HeatingEnergy {
	public static final ZoneId ZONE = ZoneId.of("Europe/Amsterdam");
	public static final int MAX_BINS = 300;

	private HeatingEnergy() { }

	public record Bin(Instant from, Instant to, DegreeHourIndex.Result result, boolean gap) { }
	public record Analysis(DegreeHourIndex.Result total, List<Bin> bins) {
		public Analysis { bins = List.copyOf(bins); }
	}

	/** Zoned plusHours follows elapsed hours: both autumn 02:00 offsets remain distinct periods. */
	public static Instant hourlyEnd(Instant start) {
		var local = start.atZone(ZONE);
		if (local.getMinute() != 0 || local.getSecond() != 0 || local.getNano() != 0) {
			throw new IllegalArgumentException("Expected an Amsterdam hourly period start");
		}
		return local.plusHours(1).toInstant();
	}

	public static Analysis calculate(AnalysisWindow window, List<DegreeHourIndex.EnergyPeriod> periods,
			TemperatureSeries indoor, TemperatureSeries outdoor) {
		var total = DegreeHourIndex.calculate(window, DegreeHourIndex.PeriodMeaning.CONFIRMED_INTERVAL_ENERGY_KWH,
				periods, indoor, outdoor);
		int size = Math.max(1, (periods.size() + MAX_BINS - 1) / MAX_BINS);
		var bins = new ArrayList<Bin>();
		for (int first = 0; first < periods.size(); first += size) {
			var group = periods.subList(first, Math.min(periods.size(), first + size));
			var result = DegreeHourIndex.calculate(window, DegreeHourIndex.PeriodMeaning.CONFIRMED_INTERVAL_ENERGY_KWH,
					group, indoor, outdoor);
			Instant from = group.getFirst().from().isBefore(window.from()) ? window.from() : group.getFirst().from();
			Instant to = group.getLast().to().isAfter(window.to()) ? window.to() : group.getLast().to();
			if (from.isBefore(to)) bins.add(new Bin(from, to, result, result.covered().compareTo(Duration.between(from, to)) < 0));
		}
		return new Analysis(total, bins);
	}
}
