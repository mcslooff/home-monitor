package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Comparator;
import java.util.regex.Pattern;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow;
import nl.tufa.poc.bme680.heating.domain.model.HeatingEnergy;
import nl.tufa.poc.bme680.heating.domain.model.DegreeHourIndex;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureSeries.Point;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.weather.domain.model.WeatherSource;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;

/**
 * Dedicated cross-source read projection. Lives next to the private Remeha codec rather than
 * exposing that format or widening existing history ports. Every read owns a five-second snapshot.
 */
@Repository
@RequiredArgsConstructor
@Slf4j
public class JdbcHeatingAnalysisRepository implements HeatingReadRepository {
	private final JdbcTemplate jdbc;
	private final PlatformTransactionManager transactions;
	private final RemehaSnapshotCodec codec = new RemehaSnapshotCodec();
	private static final Pattern IDENTIFIER = Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|^[0-9a-f]{32,}$");

	@Override
	public Catalog catalog() {
		try {
			return read(() -> {
				// Same bounded latest-per-device index pattern as the existing sensor overview.
				// One statement also reads the default generation, replacing its former separate read.
				var rows = jdbc.query("""
						SELECT 0 AS kind, CONVERT(source_id USING utf8mb4) AS identity_value, '' AS display_name
						FROM remeha_collection WHERE id=1
						UNION ALL
						SELECT 1, CONVERT(m.device_id USING utf8mb4), CONVERT(m.station_name USING utf8mb4)
						FROM (
						  SELECT device_id, MAX(measured_at) AS measured_at FROM measurement
						  GROUP BY device_id ORDER BY device_id LIMIT 257
						) latest JOIN measurement m
						  ON m.device_id=latest.device_id AND m.measured_at=latest.measured_at
						""", (r, i) -> new CatalogRow(r.getInt(1), r.getString(2), r.getString(3)), new Object[0]);
				String source = rows.stream().filter(r -> r.kind() == 0).map(CatalogRow::key).findFirst().orElse(null);
				var sensors = new LinkedHashMap<String, Choice>();
				rows.stream().filter(r -> r.kind() == 1).forEach(r -> sensors.put(r.key(),
						new Choice(r.key(), name(r.label(), r.key(), "Naamloze sensor"))));
				if (sensors.size() > MAX_CHOICES) return new Catalog(source, List.of(), Status.ROW_LIMIT);
				return new Catalog(source, distinguish(sensors), sensors.isEmpty() ? Status.EMPTY : Status.AVAILABLE);
			});
		} catch (RuntimeException failure) {
			failed("catalog", failure);
			return new Catalog(null, List.of(), Status.STORAGE);
		}
	}

	@Override
	public List<Choice> roomChoices(String source) {
		if (source == null) return List.of();
		try {
			RemehaSnapshot.requireSourceId(source);
			return read(() -> {
				var latest = jdbc.query("""
						SELECT collected_second,collected_nano FROM remeha_dashboard_snapshot WHERE source_id=?
						ORDER BY collected_second DESC,collected_nano DESC LIMIT 1
						""", (r, i) -> Instant.ofEpochSecond(r.getLong(1), r.getInt(2)), source.getBytes(StandardCharsets.US_ASCII));
				return latest.isEmpty() ? List.of() : roomSnapshot(source, null,
						new AnalysisWindow(latest.getFirst(), latest.getFirst().plusNanos(1))).choices();
			});
		} catch (RuntimeException failure) {
			failed("room_choices", failure);
			return List.of();
		}
	}

	@Override
	public String defaultSource() {
		try {
			return read(() -> jdbc.queryForObject("SELECT source_id FROM remeha_collection WHERE id=1", String.class));
		} catch (RuntimeException failure) {
			failed("generation", failure);
			return null;
		}
	}

	@Override
	public Room room(String source, String selection, AnalysisWindow window) {
		try {
			RemehaSnapshot.requireSourceId(source);
			return read(() -> roomSnapshot(source, selection, window));
		} catch (Limit limit) {
			return new Room(Source.unavailable(limit.status), List.of(), 0);
		} catch (RuntimeException failure) {
			failed("room", failure);
			return new Room(Source.unavailable(Status.STORAGE), List.of(), 0);
		}
	}

	private Room roomSnapshot(String source, String selection, AnalysisWindow window) {
		var from = window.from();
		var to = window.to();
		var parameters = new Object[]{source.getBytes(StandardCharsets.US_ASCII),
				from.getEpochSecond(), from.getEpochSecond(), from.getNano(),
				to.getEpochSecond(), to.getEpochSecond(), to.getNano()};
		String range = """
				FROM remeha_dashboard_snapshot WHERE source_id=?
				AND (collected_second>? OR (collected_second=? AND collected_nano>=?))
				AND (collected_second<? OR (collected_second=? AND collected_nano<=?))
				ORDER BY collected_second,collected_nano
				""";
		var headers = jdbc.query("SELECT collected_second,collected_nano,payload_bytes " + range + " LIMIT 8193",
				(r, i) -> new Header(Instant.ofEpochSecond(r.getLong(1), r.getInt(2)), r.getInt(3)), parameters);
		if (headers.size() > MAX_ROOM_ROWS) throw new Limit(Status.ROW_LIMIT);
		long bytes = 0;
		for (var header : headers) {
			if (header.bytes() < 2 || header.bytes() > RemehaSnapshotCodec.MAX_BYTES) throw new IllegalStateException("Invalid header");
			bytes += header.bytes();
		}
		if (bytes > MAX_ROOM_BYTES) throw new Limit(Status.BYTE_LIMIT);
		if (headers.isEmpty()) return new Room(Source.unavailable(Status.EMPTY), List.of(), 0);
		var choices = new LinkedHashMap<String, Choice>();
		var points = new ArrayList<Point>();
		Energy[] selectedEnergy = {null};
		int[] position = {0};
		jdbc.query("SELECT collected_second,collected_nano,encoding_version,payload " + range + " LIMIT 8192",
				(RowCallbackHandler) r -> {
					int index = position[0]++;
					var at = Instant.ofEpochSecond(r.getLong(1), r.getInt(2));
					byte[] payload = r.getBytes(4);
					if (index >= headers.size() || payload == null || payload.length != headers.get(index).bytes()
							|| !at.equals(headers.get(index).at())) throw new IllegalStateException("Snapshot changed");
					var snapshot = codec.decode(source, at, r.getInt(3), payload);
					BigDecimal value = null;
					for (var appliance : snapshot.dashboard().appliances()) {
						if (appliance.climateZones().presence() != RemehaField.Presence.PRESENT) continue;
						for (var zone : appliance.climateZones().value()) {
							String key = key(source, appliance.applianceId(), zone.climateZoneId());
							String house = name(text(appliance.houseName()), appliance.applianceId(), "");
							String room = name(text(zone.name()), zone.climateZoneId(), "Naamloze ruimte");
							choices.put(key, new Choice(key, house.isEmpty() || house.equals(room) ? room : house + " — " + room));
							if (choices.size() > MAX_CHOICES) throw new Limit(Status.ROW_LIMIT);
							if (key.equals(selection) && zone.applianceId().equals(appliance.applianceId())) {
								// Read once as soon as the chosen identity is known, before the remaining
								// bounded snapshot decoding can consume the transaction's SQL deadline.
								if (selectedEnergy[0] == null) selectedEnergy[0] = energy(source, appliance.applianceId(), window);
								value = zone.roomTemperature().presence() == RemehaField.Presence.PRESENT
										? zone.roomTemperature().value() : null;
							}
						}
					}
					points.add(new Point(at, value));
				}, parameters);
		if (position[0] != headers.size()) throw new IllegalStateException("Incomplete snapshot read");
		// Energy headers, latest revisions and room payloads share this repeatable-read transaction.
		var energy = selectedEnergy[0] == null ? Energy.unavailable(Status.EMPTY) : selectedEnergy[0];
		return new Room(new Source(Status.AVAILABLE, points), distinguish(choices), headers.size(), energy);
	}

	private Energy energy(String source, String appliance, AnalysisWindow window) {
		try {
			var lower = window.from().minusSeconds(3600);
			var upper = window.to();
			var parameters = new Object[]{source.getBytes(StandardCharsets.US_ASCII), appliance.getBytes(StandardCharsets.UTF_8),
					lower.getEpochSecond(), lower.getEpochSecond(), lower.getNano(),
					upper.getEpochSecond(), upper.getEpochSecond(), upper.getNano()};
			String range = """
					FROM remeha_energy_period WHERE source_id=? AND appliance_id=? AND granularity='DAILY'
					AND (period_second>? OR (period_second=? AND period_nano>=?))
					AND (period_second<? OR (period_second=? AND period_nano<?))
					ORDER BY period_second,period_nano
					""";
			var headers = jdbc.query("SELECT period_second,period_nano,payload_bytes " + range + " LIMIT 1025",
					(r, i) -> new Header(Instant.ofEpochSecond(r.getLong(1), r.getInt(2)), r.getInt(3)), parameters);
			if (headers.size() > DegreeHourIndex.MAX_ENERGY_PERIODS) return Energy.unavailable(Status.ROW_LIMIT);
			long bytes = 0;
			for (var header : headers) {
				if (header.bytes() < 2 || header.bytes() > RemehaEnergyCodec.MAX_BYTES) throw new IllegalStateException("Invalid energy header");
				bytes += header.bytes();
			}
			if (bytes > MAX_ENERGY_BYTES) return Energy.unavailable(Status.BYTE_LIMIT);
			if (headers.isEmpty()) return Energy.unavailable(Status.EMPTY);
			var periods = new ArrayList<DegreeHourIndex.EnergyPeriod>();
			var energyCodec = new RemehaEnergyCodec();
			int[] position = {0};
			int[] pending = {0};
			jdbc.query("SELECT period_second,period_nano,collected_second,collected_nano,revision,encoding_version,payload "
					+ range + " LIMIT 1024", (RowCallbackHandler) r -> {
						int index = position[0]++;
						byte[] payload = r.getBytes(7);
						var start = Instant.ofEpochSecond(r.getLong(1), r.getInt(2));
						if (index >= headers.size() || payload == null || payload.length != headers.get(index).bytes()
								|| !start.equals(headers.get(index).at()) || r.getLong(5) < 1) throw new IllegalStateException("Invalid energy revision");
						var sample = energyCodec.sample(r.getInt(6), payload);
						var collected = Instant.ofEpochSecond(r.getLong(3), r.getInt(4));
						if (!sample.request().sourceId().equals(source) || !sample.request().applianceId().equals(appliance)
								|| sample.request().granularity() != nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity.DAILY
								|| !sample.period().timeStamp().instant().equals(start) || !sample.collectedAt().equals(collected)) {
							throw new IllegalStateException("Energy identity mismatch");
						}
						Instant end;
						try { end = HeatingEnergy.hourlyEnd(start); }
						catch (IllegalArgumentException invalid) { throw new Limit(Status.INVALID_PERIOD); }
						if (!end.isAfter(window.from())) return;
						var field = sample.period().heatingEnergyConsumed();
						BigDecimal kwh = field.presence() == RemehaField.Presence.PRESENT ? field.value() : null;
						if (collected.isBefore(end)) { pending[0]++; kwh = null; }
						periods.add(new DegreeHourIndex.EnergyPeriod(start, end, kwh));
					}, parameters);
			if (position[0] != headers.size()) throw new IllegalStateException("Incomplete energy read");
			return new Energy(Status.AVAILABLE, periods, pending[0]);
		} catch (Limit limit) {
			return Energy.unavailable(limit.status);
		} catch (RuntimeException failure) {
			failed("energy", failure);
			return Energy.unavailable(Status.STORAGE);
		}
	}

	@Override
	public Source outdoor(AnalysisWindow window) {
		try {
			return read(() -> {
				var source = WeatherSource.ROTTERDAM;
				var rows = jdbc.query("""
						SELECT measured_at,station_name,latitude,longitude,contract_version,
						JSON_UNQUOTE(JSON_EXTRACT(readings,'$.ta.status')),
						JSON_UNQUOTE(JSON_EXTRACT(readings,'$.ta.number')),
						JSON_UNQUOTE(JSON_EXTRACT(readings,'$.ta.unit')),
						JSON_UNQUOTE(JSON_EXTRACT(readings,'$.ta.duration')),
						JSON_UNQUOTE(JSON_EXTRACT(readings,'$.ta.method'))
						FROM weather_observation WHERE provider=? AND collection_name=? AND station_id=?
						AND measured_at>=? AND measured_at<=? ORDER BY measured_at LIMIT 8193
						""", (r, i) -> {
							if (!source.name().equals(r.getString(2)) || source.latitude().compareTo(r.getBigDecimal(3)) != 0
									|| source.longitude().compareTo(r.getBigDecimal(4)) != 0 || source.contractVersion() != r.getInt(5)
									|| !"°C".equals(r.getString(8)) || !"-PT1M".equals(r.getString(9)) || !"mean".equals(r.getString(10))) {
								throw new IllegalStateException("Weather source contract mismatch");
							}
							var status = WeatherValue.Status.valueOf(r.getString(6));
							boolean usable = status == WeatherValue.Status.PRESENT;
							String number = r.getString(7);
							if (usable && (number == null || number.length() > 1100)) throw new IllegalStateException("Invalid weather value");
							return new Point(r.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC),
									usable ? new BigDecimal(number) : null);
						}, source.provider(), source.collection(), source.stationId(), lower(window.from()), upper(window.to()));
				return admitted(rows, MAX_WEATHER_ROWS);
			});
		} catch (RuntimeException failure) {
			failed("outdoor", failure);
			return Source.unavailable(Status.STORAGE);
		}
	}

	@Override
	public Source sensor(String deviceId, AnalysisWindow window) {
		if (deviceId == null || !deviceId.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("Invalid sensor selection");
		try {
			return read(() -> admitted(jdbc.query("""
					SELECT measured_at,temperature FROM measurement
					WHERE device_id=? AND measured_at>=? AND measured_at<=? ORDER BY measured_at LIMIT 100001
					""", (r, i) -> new Point(r.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC), r.getBigDecimal(2)),
					deviceId, lower(window.from()), upper(window.to())), MAX_SENSOR_ROWS));
		} catch (RuntimeException failure) {
			failed("sensor", failure);
			return Source.unavailable(Status.STORAGE);
		}
	}

	private Source admitted(List<Point> points, int maximum) {
		if (points.size() > maximum) return Source.unavailable(Status.ROW_LIMIT);
		return points.isEmpty() ? Source.unavailable(Status.EMPTY) : new Source(Status.AVAILABLE, points);
	}

	private <T> T read(Supplier<T> operation) {
		var transaction = new TransactionTemplate(transactions);
		transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		transaction.setReadOnly(true);
		transaction.setTimeout(5);
		return transaction.execute(status -> operation.get());
	}

	private static LocalDateTime lower(Instant at) {
		return LocalDateTime.ofInstant(at.getNano() == 0 ? at : at.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1), ZoneOffset.UTC);
	}

	private static LocalDateTime upper(Instant at) { return LocalDateTime.ofInstant(at.truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC); }

	private static String text(RemehaField<String> field) {
		return field.presence() == RemehaField.Presence.PRESENT ? field.value() : "";
	}

	private static String name(String value, String identity, String fallback) {
		if (value == null || value.isBlank() || value.equals(identity) || IDENTIFIER.matcher(value).find()) return fallback;
		String trimmed = value.strip();
		return trimmed.length() > 100 ? trimmed.substring(0, 97) + "…" : trimmed;
	}

	private static List<Choice> distinguish(Map<String, Choice> choices) {
		var counts = new java.util.HashMap<String, Long>();
		choices.values().forEach(choice -> counts.merge(choice.label(), 1L, Long::sum));
		var ordinals = new java.util.HashMap<String, Integer>();
		// Stable opaque keys determine disambiguation, but never become visible labels.
		return choices.values().stream().sorted(Comparator.comparing(Choice::key)).map(choice -> {
			int ordinal = ordinals.merge(choice.label(), 1, Integer::sum);
			return new Choice(choice.key(), choice.label() + (counts.get(choice.label()) > 1 ? " (" + ordinal + ")" : ""));
		}).sorted(Comparator.comparing(Choice::label).thenComparing(Choice::key)).toList();
	}

	private static String key(String source, String appliance, String zone) {
		try {
			String identity = source.length() + ":" + source + appliance.length() + ":" + appliance + zone.length() + ":" + zone;
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8)));
		} catch (java.security.NoSuchAlgorithmException impossible) {
			throw new IllegalStateException("SHA-256 unavailable");
		}
	}

	private static void failed(String operation, RuntimeException failure) {
		log.warn("Heating analysis read failed operation={} category={}", operation, failure.getClass().getSimpleName());
	}

	private record Header(Instant at, int bytes) { }
	private record CatalogRow(int kind, String key, String label) { }
	private static final class Limit extends RuntimeException {
		private final Status status;
		private Limit(Status status) { this.status = status; }
	}
}
