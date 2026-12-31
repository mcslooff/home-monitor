package nl.tufa.poc.bme680.remeha.infrastructure.web;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.Appliance;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingMetric;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotOverview;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTimestamp;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore.Outcome;

/** Template-safe projections only: no domain snapshot, source identity, auth state or provider clients in the model. */
public final class RemehaReadingView {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss XXX")
			.withZone(ZoneId.of("Europe/Amsterdam"));
	private RemehaReadingView() { }

	public record Cell(String label, String value, String unit, String metric, String zone, boolean available) {
		public String shortLabel() {
			return switch (label) {
				case "Kamertemperatuur", "Warmwatertemperatuur" -> "Temperatuur";
				case "Ingestelde temperatuur", "Doeltemperatuur" -> "Ingesteld";
				case "Warmtevraag (provider)" -> "Warmtevraag";
				case "Bedrijfsmodus" -> "Modus";
				default -> label;
			};
		}

		public String icon() {
			return switch (metric == null ? label : metric) {
				case "WATER_PRESSURE" -> "pressure";
				case "SET_POINT", "TARGET_SETPOINT" -> "target";
				case "DHW_TEMPERATURE" -> "water";
				case "Bedrijfsmodus" -> "radiator";
				case "Warmtevraag (provider)" -> "flame";
				default -> "temperature";
			};
		}
	}
	public record Zone(String name, List<Cell> cells, List<Cell> highlights) { }
	public record Device(String key, String name, String online, String sourceTime, String sourceAge,
			List<Cell> cells, List<Zone> climate, List<Zone> hotWater, String climateState, String hotWaterState,
			List<Cell> highlights) { }
	public record Current(String collectionState, String collectedAt, String collectionAge, String freshness,
			String attemptedAt, String succeededAt, String nextAt, boolean available, List<Device> devices,
			List<String> warnings, boolean needsManagement, String renderedAt) { }
	public record HistoryRow(String collectedAt, String sourceTime, String value, String context) { }
	public record Choice(String value, String label) { }
	public record HistoryContext(String label, List<Choice> choices) { }
	public record Point(String x, String y, String title) { }
	public record Tick(String position, String label, String anchor) { }
	public record Chart(List<String> segments, List<Point> points, String minimum, String maximum,
			List<Tick> timeTicks, List<Tick> valueTicks) { }
	public record Coverage(String selectedFrom, String selectedTo, String shownFrom, String shownTo,
			int count, int numericCount) { }
	public record Overview(boolean complete, String explanation, Chart chart, List<HistoryRow> rows, Coverage coverage) { }
	public record History(Current current, String key, String name, String metric, String label, String unit,
			String zone, String from, String to, String nextBefore, List<HistoryRow> rows, Chart chart,
			Coverage coverage, Overview overview) { }
	public record EnergyRow(String providerTime, long revision, String collectedAt, List<String> values, String selectedValue) { }
	public record Energy(Current current, String key, String name, String granularity, String from, String to,
			String nextAfter, String outcome, String fetchedAt, String nextAt, String responseCount, List<EnergyRow> rows,
			String notice, String series, String seriesLabel, String categoryLabel, List<Choice> seriesChoices, RemehaEnergyChart.View chart) { }

	public static Current current(ReadRemeha.Current value) {
		var snapshot = value.snapshot();
		String freshness = snapshot == null ? "Nog geen gegevens opgehaald" : "Recent opgehaald";
		String age = "Niet beschikbaar";
		var warnings = new ArrayList<String>();
		var state = value.status();
		if (!value.processAvailable()) {
			warnings.add("Ophalen staat uit voor deze installatie. Opgeslagen waarden blijven zichtbaar.");
		}
		switch (state.outcome()) {
			case DISABLED, AUTHENTICATION, RATE_LIMIT, REMOTE, TRANSPORT, RESPONSE, STORAGE ->
				warnings.add(collectionState(state.outcome().name()));
			default -> { }
		}
		if (snapshot != null) {
			long seconds = Duration.between(snapshot.dashboard().collectedAt(), value.renderedAt()).getSeconds();
			age = age(snapshot.dashboard().collectedAt(), value.renderedAt());
			if (seconds < 0) {
				freshness = "Ophaaltijd ligt in de toekomst";
				warnings.add("De ophaaltijd ligt in de toekomst. Controleer de tijden bij Details over gegevens.");
			} else if (seconds > value.staleAfter().getSeconds()) {
				freshness = "Verouderde gegevens";
				warnings.add("De getoonde gegevens zijn verouderd. Bekijk de ophaalstatus bij Details over gegevens.");
			}
		}
		return new Current(collectionState(state.outcome().name()), snapshot == null ? "Niet beschikbaar" : time(snapshot.dashboard().collectedAt()),
				age, freshness, time(state.attemptedAt()), time(state.succeededAt()), time(state.nextAttemptAt()),
				value.processAvailable(), snapshot == null ? List.of()
				: snapshot.dashboard().appliances().stream().map(a -> device(a, value.renderedAt())).toList(),
				List.copyOf(warnings), !value.processAvailable()
						|| state.outcome() == Outcome.DISABLED || state.outcome() == Outcome.AUTHENTICATION,
				time(value.renderedAt()));
	}

	public static Device device(Appliance a, Instant now) {
		String key = RemehaReadingKey.of(a.applianceId());
		var cells = new ArrayList<Cell>();
		cells.add(cell("Verbindingsstatus (provider)", a.applianceConnectionStatus(), "", null, null));
		cells.add(cell("Apparaattype", a.applianceType(), "", null, null));
		cells.add(cell("Bedrijfsmodus", a.operatingMode(), "", null, null));
		cells.add(cell("Actieve thermische modus", a.activeThermalMode(), "", null, null));
		cells.add(cell("Foutstatus (provider)", a.errorStatus(), "", null, null));
		cells.add(cell("Waterdruk", a.waterPressure(), "bar", "WATER_PRESSURE", null));
		cells.add(cell("Waterdruk akkoord (provider)", a.waterPressureOK(), "", null, null));
		var outside = a.outdoorTemperatureInformation().value();
		if (outside != null) {
			cells.add(cell("Buitentemperatuur apparaat", outside.applianceOutdoorTemperature(), "°C", "OUTDOOR_APPLIANCE", null));
			cells.add(cell("Buitentemperatuur internet", outside.internetOutdoorTemperature(), "°C", "OUTDOOR_INTERNET", null));
			cells.add(cell("Buitentemperatuur cloud", outside.cloudOutdoorTemperature(), "°C", "OUTDOOR_CLOUD", null));
		}
		var climate = a.climateZones().value() == null ? List.<Zone>of() : a.climateZones().value().stream().map(z -> {
			String zone = RemehaReadingKey.of(z.climateZoneId());
			var values = List.of(
					cell("Kamertemperatuur", z.roomTemperature(), "°C", "ROOM_TEMPERATURE", zone),
					cell("Ingestelde temperatuur", z.setPoint(), "°C", "SET_POINT", zone),
					cell("Volgende ingestelde temperatuur", z.nextSetpoint(), "°C", "NEXT_SET_POINT", zone),
					cell("Warmtevraag (provider)", z.activeComfortDemand(), "", null, null),
					cell("Zonemodus", z.zoneMode(), "", null, null),
					cell("Regelstrategie", z.controlStrategy(), "", null, null));
			return new Zone(name(z.name(), "Klimaatzone"), values,
					highlights(values, Set.of("Kamertemperatuur", "Ingestelde temperatuur", "Warmtevraag (provider)")));
		}).toList();
		var water = a.hotWaterZones().value() == null ? List.<Zone>of() : a.hotWaterZones().value().stream().map(z -> {
			String zone = RemehaReadingKey.of(z.hotWaterZoneId());
			var values = List.of(
					cell("Warmwatertemperatuur", z.dhwTemperature(), "°C", "DHW_TEMPERATURE", zone),
					cell("Doeltemperatuur", z.targetSetpoint(), "°C", "TARGET_SETPOINT", zone),
					cell("Comforttemperatuur", z.comfortSetPoint(), "°C", null, null),
					cell("Verlaagde temperatuur", z.reducedSetpoint(), "°C", null, null),
					cell("Warmwaterstatus / vraag (provider)", z.dhwStatus(), "", null, null),
					cell("Warmwatermodus", z.dhwZoneMode(), "", null, null));
			return new Zone(name(z.name(), "Warmwaterzone"), values,
					highlights(values, Set.of("Warmwatertemperatuur", "Doeltemperatuur")));
		}).toList();
		String online = a.applianceOnline().value() == null ? "Online-status niet beschikbaar"
				: a.applianceOnline().value() ? "Online (volgens provider)" : "Offline (volgens provider)";
		var stamp = a.currentTimestamp().value();
		String sourceAge = stamp == null || stamp.instant() == null ? "Geen bruikbare brontijd"
				: age(stamp.instant(), now);
		return new Device(key, name(a.houseName(), name(a.applianceType(), "Remeha-apparaat")), online,
				sourceTime(a.currentTimestamp()), sourceAge, List.copyOf(cells), climate, water,
				listState(a.climateZones()), listState(a.hotWaterZones()),
				highlights(cells, Set.of("Waterdruk", "Bedrijfsmodus")));
	}

	public static History history(ReadRemeha.History history) {
		String identity = RemehaReadingKey.identity(history.key());
		String zone = history.zoneKey() == null ? null : RemehaReadingKey.identity(history.zoneKey());
		var data = historyData(history.page().snapshots(), history.metric(), identity, zone);
		var overview = history.overview();
		boolean complete = overview != null && overview.status() == RemehaSnapshotOverview.Status.COMPLETE;
		var full = historyData(complete ? overview.snapshots() : List.of(), history.metric(), identity, zone);
		String explanation = complete ? "Alle opgeslagen ophaalbeurten in het gekozen venster; geen reductie of gemiddelden."
				: overview == null ? "Periodeoverzicht niet berekend."
				: overview.status() == RemehaSnapshotOverview.Status.BYTE_LIMIT
						? "Geen volledig periodeoverzicht: de snapshots overschrijden het leesbudget van 8 MiB."
						: "Geen volledig periodeoverzicht: meer dan 1536 ophaalbeurten passen niet binnen het vaste rijbudget.";
		var latest = current(history.current());
		return new History(latest, history.key(), deviceName(latest, history.key()), history.metric().name(),
				history.metric().label(), history.metric().unit(), history.zoneKey(), history.from().toString(), history.to().toString(),
				history.page().nextBefore() == null ? null : history.page().nextBefore().toString(), data.rows(),
				chart(data.samples(), null, null, history.current().staleAfter()),
				coverage(data, history.from(), history.to()),
				new Overview(complete, explanation, chart(full.samples(), history.from(), history.to(), history.current().staleAfter()),
						full.rows(), coverage(full, history.from(), history.to())));
	}

	private record HistoryData(List<HistoryRow> rows, List<Sample> samples) { }

	private static HistoryData historyData(List<RemehaSnapshot> snapshots, RemehaReadingMetric metric, String identity, String zone) {
		var rows = new ArrayList<HistoryRow>();
		var raw = new ArrayList<Sample>();
		for (var snapshot : snapshots) {
			var appliance = snapshot.dashboard().appliances().stream().filter(a -> a.applianceId().equals(identity)).findFirst().orElse(null);
			var field = metric.value(appliance, zone);
			rows.add(new HistoryRow(time(snapshot.dashboard().collectedAt()),
					appliance == null ? "Niet beschikbaar" : sourceTime(appliance.currentTimestamp()), field(field),
					appliance == null ? "Apparaat ontbreekt in deze collectie"
							: zoneName(appliance, metric.scope(), zone) + " · Bedrijfsmodus: " + field(appliance.operatingMode())));
			raw.add(new Sample(snapshot.dashboard().collectedAt(), field.value()));
		}
		return new HistoryData(List.copyOf(rows), List.copyOf(raw));
	}

	private static Coverage coverage(HistoryData data, Instant from, Instant to) {
		return new Coverage(time(from), time(to),
				data.samples().isEmpty() ? "Geen ophaalbeurten" : time(data.samples().getLast().time()),
				data.samples().isEmpty() ? "Geen ophaalbeurten" : time(data.samples().getFirst().time()),
				data.samples().size(), (int) data.samples().stream().filter(s -> s.value() != null).count());
	}

	public static HistoryContext historyContext(ReadRemeha.Current current, String key, String metricName, String zoneKey) {
		String id = RemehaReadingKey.identity(key);
		var selected = RemehaReadingMetric.valueOf(metricName);
		var appliance = current.snapshot() == null ? null : current.snapshot().dashboard().appliances().stream()
				.filter(a -> a.applianceId().equals(id)).findFirst().orElse(null);
		var choices = new ArrayList<Choice>();
		addChoices(choices, RemehaReadingMetric.Scope.APPLIANCE, null, "Apparaat");
		if (appliance != null) {
			if (appliance.climateZones().value() != null) {
				appliance.climateZones().value().forEach(z -> addChoices(choices, RemehaReadingMetric.Scope.CLIMATE,
						RemehaReadingKey.of(z.climateZoneId()), "Klimaatzone · " + name(z.name(), "Naam niet aangeleverd")));
			}
			if (appliance.hotWaterZones().value() != null) {
				appliance.hotWaterZones().value().forEach(z -> addChoices(choices, RemehaReadingMetric.Scope.HOT_WATER,
						RemehaReadingKey.of(z.hotWaterZoneId()), "Warmwaterzone · " + name(z.name(), "Naam niet aangeleverd")));
			}
		}
		String selection = metricName + (zoneKey == null ? "" : ":" + zoneKey);
		if (choices.stream().noneMatch(c -> c.value().equals(selection))) {
			addChoices(choices, selected.scope(), zoneKey, "Historische zone — niet aanwezig in de laatste collectie");
		}
		return new HistoryContext(zoneName(appliance, selected.scope(),
				zoneKey == null ? null : RemehaReadingKey.identity(zoneKey)), List.copyOf(choices));
	}

	private static void addChoices(List<Choice> choices, RemehaReadingMetric.Scope scope, String zone, String label) {
		for (var metric : RemehaReadingMetric.values()) {
			if (metric.scope() == scope) {
				choices.add(new Choice(metric.name() + (zone == null ? "" : ":" + zone), label + " — " + metric.label()));
			}
		}
	}

	private static String zoneName(Appliance appliance, RemehaReadingMetric.Scope scope, String zone) {
		if (scope == RemehaReadingMetric.Scope.APPLIANCE) return "Apparaatwaarden";
		if (appliance != null && scope == RemehaReadingMetric.Scope.CLIMATE && appliance.climateZones().value() != null) {
			var found = appliance.climateZones().value().stream().filter(z -> z.climateZoneId().equals(zone)).findFirst();
			if (found.isPresent()) return "Klimaatzone · " + name(found.get().name(), "Naam niet aangeleverd");
		}
		if (appliance != null && scope == RemehaReadingMetric.Scope.HOT_WATER && appliance.hotWaterZones().value() != null) {
			var found = appliance.hotWaterZones().value().stream().filter(z -> z.hotWaterZoneId().equals(zone)).findFirst();
			if (found.isPresent()) return "Warmwaterzone · " + name(found.get().name(), "Naam niet aangeleverd");
		}
		return "Geselecteerde zone niet aanwezig in deze collectie";
	}

	public static Energy energy(ReadRemeha.Energy energy) {
		return energy(energy, RemehaEnergySeries.HEATING_CONSUMED);
	}

	public static Energy energy(ReadRemeha.Energy energy, RemehaEnergySeries series) {
		var rows = energy.periods().stream().map(stored -> {
			var sample = stored.sample();
			var p = sample.period();
			return new EnergyRow(p.timeStamp().source(), stored.revision(), time(sample.collectedAt()), List.of(
					exact(p.heatingEnergyConsumed()), exact(p.hotWaterEnergyConsumed()), exact(p.coolingEnergyConsumed()),
					exact(p.heatingEnergyDelivered()), exact(p.hotWaterEnergyDelivered()), exact(p.coolingEnergyDelivered())),
					exact(series.value(p)));
		}).toList();
		var status = energy.status();
		var latest = current(energy.current());
		return new Energy(latest, energy.key(), deviceName(latest, energy.key()), energy.granularity().name(),
				energy.from().toString(), energy.to().toString(), energy.nextAfter() == null ? null : energy.nextAfter().toString(),
				status == null ? "Nog geen energie-ophaalstatus vastgelegd" : status.outcome().name(),
				status == null ? "Niet beschikbaar" : time(status.collectedAt()),
				status == null ? "Niet beschikbaar" : time(status.nextAttemptAt()),
				status == null || status.periodCount() == null ? "Niet beschikbaar" : status.periodCount().toString(), rows,
				status == null ? "" : switch (status.outcome()) {
					case SUCCESS -> "";
					case EMPTY -> "Remeha gaf bij de laatste energieophaalbeurt geen perioden terug. Dit betekent niet nulverbruik.";
					default -> "Het ophalen van energiegegevens is niet gelukt. Eerdere opgeslagen perioden blijven zichtbaar.";
				}, series.name(), series.label(), switch (energy.granularity()) {
					case DAILY -> "Uurgegevens (DAILY)";
					case MONTHLY -> "Daggegevens (MONTHLY)";
					case YEARLY -> "Maandgegevens (YEARLY)";
				}, java.util.Arrays.stream(RemehaEnergySeries.values()).map(s -> new Choice(s.name(), s.label())).toList(),
				RemehaEnergyChart.create(energy.periods(), series));
	}

	private static String deviceName(Current value, String key) {
		return value.devices().stream().filter(d -> d.key().equals(key)).map(Device::name).findFirst()
				.orElse("Historisch apparaat — niet aanwezig in de laatste collectie");
	}

	private static String listState(RemehaField<? extends List<?>> field) {
		return field.presence() == RemehaField.Presence.MISSING ? "Zones niet aangeleverd in deze collectie"
				: field.presence() == RemehaField.Presence.NULL ? "Zones expliciet zonder waarde (null)"
				: field.value().isEmpty() ? "Geen zones in deze collectie" : "";
	}

	private static Cell cell(String label, RemehaField<?> value, String unit, String metric, String zone) {
		return new Cell(label, field(value), unit, metric, zone, value != null && value.value() != null);
	}

	private static List<Cell> highlights(List<Cell> cells, Set<String> labels) {
		return cells.stream().filter(cell -> labels.contains(cell.label())).toList();
	}

	private static String age(Instant at, Instant now) {
		long seconds = Duration.between(at, now).getSeconds();
		if (seconds < 0) return "Tijd ligt in de toekomst";
		if (seconds < 60) return "minder dan een minuut geleden";
		if (seconds < 3600) return seconds / 60 + (seconds < 120 ? " minuut geleden" : " minuten geleden");
		if (seconds < 86400) return seconds / 3600 + " uur geleden";
		return seconds / 86400 + (seconds < 172800 ? " dag geleden" : " dagen geleden");
	}

	public static String field(RemehaField<?> field) {
		if (field == null || field.presence() == RemehaField.Presence.MISSING) { return "Niet aangeleverd"; }
		if (field.presence() == RemehaField.Presence.NULL) { return "Geen waarde (null)"; }
		if (field.value() instanceof BigDecimal number) {
			return decimal(number.setScale(2, RoundingMode.HALF_UP));
		}
		if (field.value() instanceof Boolean bool) { return bool ? "Ja" : "Nee"; }
		return field.value().toString();
	}

	private static String exact(RemehaField<BigDecimal> field) {
		return field.value() == null ? field(field) : decimal(field.value());
	}

	private static String decimal(BigDecimal value) {
		var number = value.stripTrailingZeros();
		// Avoid expanding extreme exponents into huge template strings. Scientific notation does not round energy values.
		return number.precision() - number.scale() > 40 || number.scale() > 40
				? number.toEngineeringString() : number.toPlainString();
	}

	private static String name(RemehaField<String> field, String fallback) {
		return field.value() == null || field.value().isBlank() ? fallback : field.value();
	}

	private static String sourceTime(RemehaField<RemehaTimestamp> stamp) {
		return stamp.value() == null || stamp.value().instant() == null ? "Niet beschikbaar"
				: time(stamp.value().instant());
	}

	private static String time(Instant instant) {
		return instant == null || instant.equals(Instant.EPOCH) ? "Niet beschikbaar" : TIME.format(instant);
	}

	private static String collectionState(String outcome) {
		return switch (outcome) {
			case "DISABLED" -> "Uitlezen is uitgeschakeld. Je ziet de laatst opgeslagen waarden.";
			case "AUTHENTICATION" -> "De koppeling met Remeha moet opnieuw worden aangemeld. Je ziet de laatst opgeslagen waarden.";
			case "RATE_LIMIT" -> "Remeha vraagt ons te wachten voordat er opnieuw gegevens worden opgehaald.";
			case "REMOTE", "TRANSPORT" -> "Remeha is tijdelijk niet bereikbaar. Je ziet eerder opgehaalde waarden.";
			case "RESPONSE" -> "Het laatste antwoord van Remeha kon niet worden verwerkt. Je ziet de laatst opgeslagen waarden.";
			case "STORAGE" -> "Het opslaan van nieuwe gegevens is niet bevestigd. Je ziet de laatst bevestigde waarden.";
			case "RUNNING" -> "Ophalen is bezig. De laatst opgeslagen waarden blijven zichtbaar.";
			case "SUCCESS" -> "Laatste keer ophalen geslaagd.";
			default -> "Er wordt gewacht op toestemming of een gepland ophaalmoment.";
		};
	}

	private record Sample(Instant time, BigDecimal value) { }
	private static Chart chart(List<Sample> input, Instant from, Instant to, Duration maximumGap) {
		var samples = new ArrayList<>(input);
		Collections.reverse(samples);
		var numbers = samples.stream().map(Sample::value).filter(java.util.Objects::nonNull).toList();
		if (numbers.isEmpty()) {
			return new Chart(List.of(), List.of(), "Niet beschikbaar", "Niet beschikbaar", List.of(), List.of());
		}
		var min = numbers.stream().min(BigDecimal::compareTo).orElseThrow();
		var max = numbers.stream().max(BigDecimal::compareTo).orElseThrow();
		var padding = min.signum() == 0 ? BigDecimal.ONE : min.abs().multiply(new BigDecimal("0.05"));
		var lower = min.compareTo(max) == 0 ? min.subtract(padding) : min;
		var upper = min.compareTo(max) == 0 ? max.add(padding) : max;
		var span = upper.subtract(lower);
		var points = new ArrayList<Point>();
		var segments = new ArrayList<String>();
		var segment = new ArrayList<String>();
		Instant first = from == null ? samples.getFirst().time() : from;
		Instant last = to == null ? samples.getLast().time() : to;
		long nanos = Math.max(1, Duration.between(first, last).toNanos());
		Instant previous = null;
		for (var sample : samples) {
			if (previous != null && Duration.between(previous, sample.time()).compareTo(maximumGap) > 0) {
				if (!segment.isEmpty()) { segments.add(String.join(" ", segment)); segment.clear(); }
			}
			previous = sample.time();
			if (sample.value() == null) {
				if (!segment.isEmpty()) { segments.add(String.join(" ", segment)); segment.clear(); }
				continue;
			}
			double x = first.equals(last) ? 435 : 100 + 670 * (double) Duration.between(first, sample.time()).toNanos() / nanos;
			double y = 230 - 200 * sample.value().subtract(lower).divide(span, MathContext.DECIMAL64).doubleValue();
			String sx = String.format(Locale.ROOT, "%.2f", x);
			String sy = String.format(Locale.ROOT, "%.2f", y);
			segment.add(sx + "," + sy);
			points.add(new Point(sx, sy, time(sample.time()) + " — " + decimal(sample.value()) + " · " + sample.time()));
		}
		if (!segment.isEmpty()) { segments.add(String.join(" ", segment)); }
		var times = new ArrayList<Tick>();
		var formatter = DateTimeFormatter.ofPattern("dd-MM HH:mm:ss XXX").withZone(ZoneId.of("Europe/Amsterdam"));
		if (first.equals(last)) {
			times.add(new Tick("435", formatter.format(first), "middle"));
		} else {
			times.add(new Tick("100", formatter.format(first), "start"));
			times.add(new Tick("435", formatter.format(first.plusNanos(nanos / 2)), "middle"));
			times.add(new Tick("770", formatter.format(last), "end"));
		}
		var values = List.of(new Tick("230", scaleLabel(lower), "end"),
				new Tick("130", scaleLabel(lower.add(span.divide(BigDecimal.valueOf(2)))), "end"),
				new Tick("30", scaleLabel(upper), "end"));
		return new Chart(List.copyOf(segments), List.copyOf(points), decimal(min), decimal(max), List.copyOf(times), values);
	}

	private static String scaleLabel(BigDecimal value) {
		var rounded = value.round(new MathContext(5)).stripTrailingZeros();
		return rounded.precision() - rounded.scale() > 7 || rounded.scale() > 6
				? rounded.toEngineeringString() : rounded.toPlainString();
	}
}
