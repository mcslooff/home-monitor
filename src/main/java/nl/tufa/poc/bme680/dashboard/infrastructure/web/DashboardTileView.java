package nl.tufa.poc.bme680.dashboard.infrastructure.web;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import nl.tufa.poc.bme680.dashboard.application.ReadWeather;
import nl.tufa.poc.bme680.remeha.application.ReadRemeha;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.infrastructure.web.RemehaReadingView;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;

/** Stored values and application-calculated indications. No merged snapshots or per-tile reads. */
public final class DashboardTileView {
	private static final DateTimeFormatter FALLBACK = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss").withZone(ZoneOffset.UTC);

	private DashboardTileView() { }

	public record Tile(String key, String icon, String label, String value, String unit, String note,
			String path, boolean available, boolean numeric, String indicatorClass, WindIndicationView.Indication indication) {
		public Tile(String key, String icon, String label, String value, String unit, String note,
				String path, boolean available, boolean numeric) {
			this(key, icon, label, value, unit, note, path, available, numeric, null, null);
		}
		public Tile(String key, String icon, String label, String value, String unit, String note,
				String path, boolean available, boolean numeric, String indicatorClass) {
			this(key, icon, label, value, unit, note, path, available, numeric, indicatorClass, null);
		}
	}
	public record Subgroup(String id, String label, List<Tile> tiles) { }
	public record Group(String id, String label, String timestamp, String fallbackTime, String timeLabel,
			String warning, String empty, List<Tile> tiles, List<Subgroup> subgroups, String path, String linkLabel) { }
	public record Remeha(List<Group> groups, String warning, String empty) { }

	public static Group sensor(LiveReadingView reading) {
		String path = "/dashboard/sources/" + reading.deviceId();
		var dew = reading.calculated().get(1);
		var tiles = new ArrayList<>(List.of(
				sensorValue("temperature", "thermometer", "Temperatuur", reading.temperature(), "°C", "", path, "temperature"),
				sensorValue("humidity", "drop", "Luchtvochtigheid", reading.humidity(), "%", "", path, "humidity"),
				sensorValue("pressure", "gauge", "Luchtdruk", reading.pressure(), "hPa", "", path, "air_pressure"),
				sensorValue("gas", "air", "Gasweerstand", reading.gas(), "kΩ", "", path, "gas_resistance"),
				sensorValue("battery", "battery", "Voedingsspanning", reading.battery(), "V", "", path, "battery_voltage"),
				tile("dew", "dew", "Dauwpunt / rijppunt", dew.value(), "°C", "", path, true),
				new Tile("iaq", "air", "IAQ", reading.iaq().value(), "", reading.iaq().available() ? "lager is beter" : reading.iaq().reason(),
						path + "#iaq", reading.iaq().available(), true, reading.iaq().indicatorClass())));
		if (reading.apparentTemperature() != null) {
			tiles.add(apparentTemperature(reading.apparentTemperature(), "Binnen · indicatief", path + "#apparent-temperature"));
		}
		return group("source-" + reading.deviceId(), "Sensor · " + reading.label(), Instant.parse(reading.measuredAt()), "Gemeten",
				reading.future() ? "De meettijd ligt in de toekomst. Controleer de bronklok."
						: reading.stale() ? "Verouderde meting. Je ziet de laatst opgeslagen meetrij." : null,
				null, List.copyOf(tiles), List.of(), path, "Alle waarden en historie");
	}

	private static Tile sensorValue(String key, String icon, String label, String value, String unit, String note, String path, String metric) {
		return tile(key, icon, label, value, unit, note, path + "/history?metric=" + metric, true);
	}

	public static Group weather(ReadWeather.Current current) {
		var view = WeatherView.from(current);
		var stored = current.observation();
		String warning = !view.freshness().equals("Recente waarneming") && stored != null ? view.freshness() + "." : null;
		if (!view.importState().equals("Import ingeschakeld")) warning = append(warning, view.importState() + ".");
		if (view.failure() != null) warning = append(warning, "Ophalen is niet geslaagd. Bekijk de brongegevens.");
		if (current.observationUnavailable()) warning = append(warning, "KNMI-gegevens konden niet worden gelezen.");
		var tiles = new ArrayList<Tile>();
		if (stored != null) {
			tiles.add(weatherValue(current, WeatherParameter.ta, "thermometer", "Buitentemperatuur", ""));
			tiles.add(weatherValue(current, WeatherParameter.rh, "drop", "Luchtvochtigheid", ""));
			tiles.add(weatherValue(current, WeatherParameter.ff, "air", "Windsnelheid", "Gemiddelde · maximaal 10 min"));
			tiles.add(weatherValue(current, WeatherParameter.dd, "compass", "Windrichting", ""));
			tiles.add(weatherValue(current, WeatherParameter.R1H, "rain", "Neerslag", "Afgelopen uur"));
			tiles.add(weatherValue(current, WeatherParameter.pp, "gauge", "Luchtdruk", "Zeeniveau"));
			tiles.add(apparentTemperature(view.apparentTemperature(), "Buiten · schaduw", "/dashboard/weather#apparent-temperature"));
		}
		return group("weather-station", "KNMI · Rotterdam Airport", stored == null ? null : stored.observation().measuredAt(),
				"Gemeten", warning, stored == null ? "Nog geen leesbare opgeslagen KNMI-waarneming." : null,
				List.copyOf(tiles), List.of(), "/dashboard/weather", "Alle waarnemingen en historie");
	}

	private static Tile apparentTemperature(ApparentTemperatureView indication, String note, String path) {
		return new Tile("apparent-temperature", "thermometer", "Gevoelstemperatuur", indication.value(),
				indication.available() ? "°C" : "", note, path, indication.available(), true);
	}

	private static Tile weatherValue(ReadWeather.Current current, WeatherParameter parameter, String icon, String label, String note) {
		var value = current.observation().observation().values().get(parameter);
		var field = WeatherField.of(parameter);
		boolean usable = value != null && value.status() == WeatherValue.Status.PRESENT && value.number() != null;
		if (usable && parameter == WeatherParameter.dd) {
			usable = value.number().signum() >= 0 && value.number().compareTo(BigDecimal.valueOf(360)) <= 0;
		}
		String display = usable ? number(value.number(), parameter == WeatherParameter.dd ? 0 : 2) : "—";
		var indication = switch (parameter) {
			case dd -> WindIndicationView.direction(value);
			case ff -> WindIndicationView.beaufort(value);
			default -> null;
		};
		return new Tile(parameter.name(), icon, label, display, usable ? field.unit() : "", note,
				"/dashboard/weather/history?metric=" + parameter.name(), usable, true, null, indication);
	}

	public static Remeha remeha(ReadRemeha.Current current) {
		var summary = RemehaReadingView.current(current);
		var groups = new ArrayList<Group>();
		var snapshot = current.snapshot();
		if (snapshot != null) {
			for (var appliance : snapshot.dashboard().appliances().stream()
					.sorted(Comparator.comparing(a -> a.applianceId())).toList()) {
				var device = RemehaReadingView.device(appliance, current.renderedAt());
				String path = "/dashboard/remeha/" + device.key();
				var subgroups = new ArrayList<Subgroup>();
				if (appliance.climateZones().value() != null) {
					for (var zone : appliance.climateZones().value().stream()
							.sorted(Comparator.comparing(z -> z.climateZoneId())).toList()) {
						String key = RemehaReadingKey.of(zone.climateZoneId());
						var cells = device.climate().stream().filter(z -> z.cells().getFirst().zone().equals(key)).findFirst().orElseThrow();
						subgroups.add(new Subgroup("climate-" + device.key() + "-" + key,
								"Klimaatzone · " + cells.name(), cells.highlights().stream().map(c -> remehaValue(c, path)).toList()));
					}
				}
				if (appliance.hotWaterZones().value() != null) {
					for (var zone : appliance.hotWaterZones().value().stream()
							.sorted(Comparator.comparing(z -> z.hotWaterZoneId())).toList()) {
						String key = RemehaReadingKey.of(zone.hotWaterZoneId());
						var cells = device.hotWater().stream().filter(z -> z.cells().getFirst().zone().equals(key)).findFirst().orElseThrow();
						subgroups.add(new Subgroup("water-" + device.key() + "-" + key,
								"Warmwaterzone · " + cells.name(), List.of(remehaValue(cells.cells().getFirst(), path))));
					}
				}
				String warning = Boolean.FALSE.equals(appliance.applianceOnline().value()) ? "Apparaat offline volgens de provider." : null;
				groups.add(group("remeha-" + device.key(), "Remeha · " + device.name(), snapshot.dashboard().collectedAt(), "Opgehaald",
						warning, null, device.highlights().stream().map(c -> remehaValue(c, path)).toList(),
						List.copyOf(subgroups), path, "Alle waarden, historie en energie"));
			}
		}
		return new Remeha(List.copyOf(groups), summary.warnings().isEmpty() ? null : String.join(" ", summary.warnings()),
				groups.isEmpty() ? "Nog geen opgeslagen Remeha-apparaten. Andere bronnen blijven beschikbaar." : null);
	}

	private static Tile remehaValue(RemehaReadingView.Cell cell, String path) {
		boolean numeric = cell.metric() != null;
		return new Tile(cell.metric() == null ? cell.label() : cell.metric(), switch (cell.icon()) {
			case "pressure" -> "gauge";
			case "temperature" -> "thermometer";
			default -> cell.icon();
		}, cell.label().equals("Warmwatertemperatuur") ? "Warm water" : cell.shortLabel(),
				!cell.available() ? "—" : numeric ? number(new BigDecimal(cell.value()), 3) : statusValue(cell),
				cell.available() ? cell.unit() : "",
				"",
				cell.metric() == null ? path : path + "/history?metric=" + cell.metric() + (cell.zone() == null ? "" : "&zone=" + cell.zone()),
				cell.available(), numeric);
	}

	private static String statusValue(RemehaReadingView.Cell cell) {
		return List.of("Modus", "Warmtevraag").contains(cell.shortLabel())
				? cell.value().replaceAll("(?<!^)(?=\\p{Lu})", " ") : cell.value();
	}

	private static Tile tile(String key, String icon, String label, String value, String unit, String note, String path, boolean numeric) {
		boolean available = !List.of("Niet aangeleverd", "Geen waarde (null)", "Niet berekenbaar", "Nog niet berekend", "—").contains(value);
		String display = available && numeric ? number(new BigDecimal(value), 3) : available ? value : "—";
		return new Tile(key, icon, label, display, available ? unit : "", note, path, available, numeric);
	}

	private static String number(BigDecimal number, int places) {
		if (number.precision() - (long) number.scale() > 40 || Math.abs((long) number.scale()) > 1000) {
			return number.stripTrailingZeros().toEngineeringString().replace('.', ',');
		}
		return number.setScale(places, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString().replace('.', ',');
	}

	private static Group group(String id, String label, Instant time, String timeLabel, String warning, String empty,
			List<Tile> tiles, List<Subgroup> subgroups, String path, String linkLabel) {
		return new Group(id, label, time == null ? null : time.toString(), time == null ? null : FALLBACK.format(time),
				timeLabel, warning, empty, tiles, subgroups, path, linkLabel);
	}

	private static String append(String existing, String extra) { return existing == null ? extra : existing + " " + extra; }
}
