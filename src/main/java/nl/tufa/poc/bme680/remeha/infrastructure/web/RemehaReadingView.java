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

import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.Appliance;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTimestamp;

/** Template-safe projections only: no domain snapshot, source identity, auth state or provider clients in the model. */
public final class RemehaReadingView {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss XXX")
			.withZone(ZoneId.of("Europe/Amsterdam"));
	private RemehaReadingView() { }

	public record Cell(String label, String value, String unit, String metric, String zone) { }
	public record Zone(String name, List<Cell> cells) { }
	public record Device(String key, String name, String online, String sourceTime, String sourceAge,
			List<Cell> cells, List<Zone> climate, List<Zone> hotWater, String climateState, String hotWaterState) { }
	public record Current(String collectionState, String collectedAt, String collectionAge, String freshness,
			String attemptedAt, String succeededAt, String nextAt, boolean available, List<Device> devices) { }
	public record HistoryRow(String collectedAt, String sourceTime, String value, String context) { }
	public record Point(String x, String y, String title) { }
	public record Chart(List<String> segments, List<Point> points, String minimum, String maximum) { }
	public record History(Current current, String key, String name, String metric, String label, String unit,
			String zone, String from, String to, String nextBefore, List<HistoryRow> rows, Chart chart) { }
	public record EnergyRow(String providerTime, long revision, String collectedAt, List<String> values) { }
	public record Energy(Current current, String key, String name, String granularity, String from, String to,
			String nextAfter, String outcome, String fetchedAt, String nextAt, String responseCount, List<EnergyRow> rows) { }

	public static Current current(ReadRemeha.Current value) {
		var snapshot = value.snapshot();
		String freshness = snapshot == null ? "Nog geen opgeslagen dashboardgegevens" : "Ophaalgegevens binnen de verwachte ouderdom";
		String age = "Niet beschikbaar";
		if (snapshot != null) {
			long seconds = Duration.between(snapshot.dashboard().collectedAt(), value.renderedAt()).getSeconds();
			age = seconds + " s";
			if (seconds < 0) {
				freshness = "Ophaaltijd ligt in de toekomst; geen versheidsclaim";
			} else if (seconds > value.staleAfter().getSeconds()) {
				freshness = "Verouderde ophaalgegevens";
			}
		}
		var state = value.status();
		return new Current(collectionState(state.outcome().name()), snapshot == null ? "Niet beschikbaar" : time(snapshot.dashboard().collectedAt()),
				age, freshness, time(state.attemptedAt()), time(state.succeededAt()), time(state.nextAttemptAt()),
				value.processAvailable(), snapshot == null ? List.of()
				: snapshot.dashboard().appliances().stream().map(a -> device(a, value.renderedAt())).toList());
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
			return new Zone(name(z.name(), "Klimaatzone"), List.of(
					cell("Kamertemperatuur", z.roomTemperature(), "°C", "ROOM_TEMPERATURE", zone),
					cell("Ingestelde temperatuur", z.setPoint(), "°C", "SET_POINT", zone),
					cell("Volgende ingestelde temperatuur", z.nextSetpoint(), "°C", "NEXT_SET_POINT", zone),
					cell("Warmtevraag (provider)", z.activeComfortDemand(), "", null, null),
					cell("Zonemodus", z.zoneMode(), "", null, null),
					cell("Regelstrategie", z.controlStrategy(), "", null, null)));
		}).toList();
		var water = a.hotWaterZones().value() == null ? List.<Zone>of() : a.hotWaterZones().value().stream().map(z -> {
			String zone = RemehaReadingKey.of(z.hotWaterZoneId());
			return new Zone(name(z.name(), "Warmwaterzone"), List.of(
					cell("Warmwatertemperatuur", z.dhwTemperature(), "°C", "DHW_TEMPERATURE", zone),
					cell("Doeltemperatuur", z.targetSetpoint(), "°C", "TARGET_SETPOINT", zone),
					cell("Comforttemperatuur", z.comfortSetPoint(), "°C", null, null),
					cell("Verlaagde temperatuur", z.reducedSetpoint(), "°C", null, null),
					cell("Warmwaterstatus / vraag (provider)", z.dhwStatus(), "", null, null),
					cell("Warmwatermodus", z.dhwZoneMode(), "", null, null)));
		}).toList();
		String online = a.applianceOnline().value() == null ? "Online-status niet beschikbaar"
				: a.applianceOnline().value() ? "Online (volgens provider)" : "Offline (volgens provider)";
		var stamp = a.currentTimestamp().value();
		String sourceAge = stamp == null || stamp.instant() == null ? "Geen bruikbare brontijd; ophaaltijd is geen vervanging"
				: stamp.instant().isAfter(now) ? "Brontijd ligt in de toekomst; geen versheidsclaim"
				: Duration.between(stamp.instant(), now).getSeconds() + " s";
		return new Device(key, name(a.houseName(), name(a.applianceType(), "Remeha-apparaat")), online,
				sourceTime(a.currentTimestamp()), sourceAge, List.copyOf(cells), climate, water,
				listState(a.climateZones()), listState(a.hotWaterZones()));
	}

	public static History history(ReadRemeha.History history) {
		String identity = RemehaReadingKey.identity(history.key());
		String zone = history.zoneKey() == null ? null : RemehaReadingKey.identity(history.zoneKey());
		var rows = new ArrayList<HistoryRow>();
		var raw = new ArrayList<Sample>();
		for (var snapshot : history.page().snapshots()) {
			var appliance = snapshot.dashboard().appliances().stream().filter(a -> a.applianceId().equals(identity)).findFirst().orElse(null);
			var field = history.metric().value(appliance, zone);
			rows.add(new HistoryRow(time(snapshot.dashboard().collectedAt()),
					appliance == null ? "Niet beschikbaar" : sourceTime(appliance.currentTimestamp()), field(field),
					appliance == null ? "Apparaat ontbreekt in deze collectie" : "Bedrijfsmodus: " + field(appliance.operatingMode())));
			raw.add(new Sample(snapshot.dashboard().collectedAt(), field.value()));
		}
		var latest = current(history.current());
		return new History(latest, history.key(), deviceName(latest, history.key()), history.metric().name(),
				history.metric().label(), history.metric().unit(), history.zoneKey(), history.from().toString(), history.to().toString(),
				history.page().nextBefore() == null ? null : history.page().nextBefore().toString(), List.copyOf(rows), chart(raw));
	}

	public static Energy energy(ReadRemeha.Energy energy) {
		var rows = energy.periods().stream().map(stored -> {
			var sample = stored.sample();
			var p = sample.period();
			return new EnergyRow(p.timeStamp().source(), stored.revision(), time(sample.collectedAt()), List.of(
					exact(p.heatingEnergyConsumed()), exact(p.hotWaterEnergyConsumed()), exact(p.coolingEnergyConsumed()),
					exact(p.heatingEnergyDelivered()), exact(p.hotWaterEnergyDelivered()), exact(p.coolingEnergyDelivered())));
		}).toList();
		var status = energy.status();
		var latest = current(energy.current());
		return new Energy(latest, energy.key(), deviceName(latest, energy.key()), energy.granularity().name(),
				energy.from().toString(), energy.to().toString(), energy.nextAfter() == null ? null : energy.nextAfter().toString(),
				status == null ? "Nog geen energie-ophaalstatus vastgelegd" : status.outcome().name(),
				status == null ? "Niet beschikbaar" : time(status.collectedAt()),
				status == null ? "Niet beschikbaar" : time(status.nextAttemptAt()),
				status == null || status.periodCount() == null ? "Niet beschikbaar" : status.periodCount().toString(), rows);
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
		return new Cell(label, field(value), unit, metric, zone);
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
		return stamp.value() == null || stamp.value().instant() == null ? "Niet beschikbaar (ontbrekend, null of provider-sentinel)"
				: time(stamp.value().instant());
	}

	private static String time(Instant instant) {
		return instant == null || instant.equals(Instant.EPOCH) ? "Niet beschikbaar" : TIME.format(instant);
	}

	private static String collectionState(String outcome) {
		return switch (outcome) {
			case "DISABLED" -> "Uitlezen uitgeschakeld; opgeslagen gegevens blijven zichtbaar";
			case "AUTHENTICATION" -> "Authenticatie gepauzeerd; expliciete hervalidatie door beheerder nodig";
			case "RATE_LIMIT" -> "Provider begrenst verzoeken; collector wacht";
			case "REMOTE", "TRANSPORT" -> "Provider tijdelijk niet bereikbaar; oudere gegevens zijn niet opnieuw vers";
			case "RESPONSE" -> "Laatste providerantwoord onbruikbaar; controleer de afzonderlijke energiestatus";
			case "STORAGE" -> "Opslaguitkomst onzeker; geen nieuwe versheidsclaim";
			case "RUNNING" -> "Collectie bezig; alleen eerder gecommitte gegevens worden getoond";
			case "SUCCESS" -> "Laatste dashboardcollectie geslaagd; geen bewijs van apparaatgezondheid of actuele brontijd";
			default -> "Wacht op toestemming of een geplande collectie";
		};
	}

	private record Sample(Instant time, BigDecimal value) { }
	private static Chart chart(List<Sample> input) {
		var samples = new ArrayList<>(input);
		Collections.reverse(samples);
		var numbers = samples.stream().map(Sample::value).filter(java.util.Objects::nonNull).toList();
		if (numbers.isEmpty()) { return new Chart(List.of(), List.of(), "Niet beschikbaar", "Niet beschikbaar"); }
		var min = numbers.stream().min(BigDecimal::compareTo).orElseThrow();
		var max = numbers.stream().max(BigDecimal::compareTo).orElseThrow();
		var span = max.subtract(min);
		var points = new ArrayList<Point>();
		var segments = new ArrayList<String>();
		var segment = new ArrayList<String>();
		Instant first = samples.getFirst().time();
		double seconds = Math.max(1, Duration.between(first, samples.getLast().time()).toNanos() / 1e9);
		for (var sample : samples) {
			if (sample.value() == null) {
				if (!segment.isEmpty()) { segments.add(String.join(" ", segment)); segment.clear(); }
				continue;
			}
			double x = 20 + 760 * (Duration.between(first, sample.time()).toNanos() / 1e9) / seconds;
			double y = span.signum() == 0 ? 120 : 220 - 200 * sample.value().subtract(min).divide(span, MathContext.DECIMAL64).doubleValue();
			String sx = String.format(Locale.ROOT, "%.2f", x);
			String sy = String.format(Locale.ROOT, "%.2f", y);
			segment.add(sx + "," + sy);
			points.add(new Point(sx, sy, time(sample.time()) + " — " + decimal(sample.value())));
		}
		if (!segment.isEmpty()) { segments.add(String.join(" ", segment)); }
		return new Chart(List.copyOf(segments), List.copyOf(points), decimal(min), decimal(max));
	}
}
