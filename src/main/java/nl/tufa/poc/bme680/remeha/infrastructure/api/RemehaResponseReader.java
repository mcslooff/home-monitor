package nl.tufa.poc.bme680.remeha.infrastructure.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.Appliance;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.AutoFilling;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.ClimateZone;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.HolidaySchedule;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.HotWaterZone;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.OutdoorTemperature;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.PreHeat;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.SetPointRanges;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.TemporaryOverride;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Period;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTechnicalDetails;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTechnicalDetails.Gateway;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTimestamp;

/** Pure, bounded decoding. No network, authentication, retries, Spring activation or persistence. */
public final class RemehaResponseReader {
	public static final int MAX_RESPONSE_BYTES = 1_048_576;
	public static final int MAX_APPLIANCES = 32;
	public static final int MAX_ZONES_PER_TYPE = 32;
	public static final int MAX_ENERGY_PERIODS = 400;
	public static final int MAX_GATEWAYS = 32;
	public static final int MAX_STRING_LENGTH = 4096;
	public static final int MAX_DEPTH = 24;
	public static final int MAX_NUMBER_LENGTH = 100;

	private final JsonMapper mapper = JsonMapper.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_DEPTH)
					.maxStringLength(MAX_STRING_LENGTH).maxNameLength(256)
					.maxNumberLength(MAX_NUMBER_LENGTH).build())
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
			.enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

	public RemehaDashboard dashboard(byte[] bytes, Instant collectedAt) {
		return safely(() -> {
			var appliances = list(root(bytes).path("appliances"), MAX_APPLIANCES, this::appliance);
			unique(appliances.stream().map(Appliance::applianceId).toList());
			return new RemehaDashboard(collectedAt, appliances);
		});
	}

	public RemehaEnergyResponse energy(byte[] bytes) {
		return safely(() -> {
			var root = root(bytes);
			var periods = list(root.path("data"), MAX_ENERGY_PERIODS, this::period);
			unique(periods.stream().map(p -> p.timeStamp().instant()).toList());
			return new RemehaEnergyResponse(time(root, "startDateTimeUsed"), time(root, "endDateTimeUsed"), periods);
		});
	}

	public RemehaTechnicalDetails technicalDetails(byte[] bytes) {
		return safely(() -> {
			var root = root(bytes);
			return new RemehaTechnicalDetails(text(root, "applianceName"),
					field(root, "internetConnectedGateways", n -> list(n, MAX_GATEWAYS,
							g -> new Gateway(text(g, "name"), text(g, "hardwareVersion"), text(g, "softwareVersion")))));
		});
	}

	private Appliance appliance(JsonNode n) {
		String id = id(n, "applianceId");
		var climate = field(n, "climateZones", z -> list(z, MAX_ZONES_PER_TYPE, this::climateZone));
		var hotWater = field(n, "hotWaterZones", z -> list(z, MAX_ZONES_PER_TYPE, this::hotWaterZone));
		if (climate.value() != null) {
			unique(climate.value().stream().map(ClimateZone::climateZoneId).toList());
			climate.value().forEach(z -> require(id.equals(z.applianceId())));
		}
		if (hotWater.value() != null) {
			unique(hotWater.value().stream().map(HotWaterZone::hotWaterZoneId).toList());
			hotWater.value().forEach(z -> require(id.equals(z.applianceId())));
		}
		return Appliance.builder()
				.applianceId(id)
				.applianceOnline(bool(n, "applianceOnline"))
				.applianceConnectionStatus(text(n, "applianceConnectionStatus"))
				.applianceType(text(n, "applianceType"))
				.pairingStatus(text(n, "pairingStatus"))
				.houseName(text(n, "houseName"))
				.errorStatus(text(n, "errorStatus"))
				.activeThermalMode(text(n, "activeThermalMode"))
				.operatingMode(text(n, "operatingMode"))
				.outdoorTemperatureInformation(field(n, "outdoorTemperatureInformation", this::outdoor))
				.currentTimestamp(time(n, "currentTimestamp"))
				.holidaySchedule(field(n, "holidaySchedule",
						h -> new HolidaySchedule(time(h, "startTime"), time(h, "endTime"), bool(h, "active"))))
				.autoFillingMode(text(n, "autoFillingMode"))
				.autoFilling(field(n, "autoFilling", a -> new AutoFilling(text(a, "mode"), text(a, "status"))))
				.waterPressure(number(n, "waterPressure"))
				.waterPressureOK(bool(n, "waterPressureOK"))
				.capabilities(capabilities(n))
				.hasOverwrittenActivityNames(bool(n, "hasOverwrittenActivityNames"))
				.gasCalorificValue(number(n, "gasCalorificValue"))
				.isActive(bool(n, "isActive"))
				.hotWaterZones(hotWater)
				.climateZones(climate)
				.build();
	}

	private ClimateZone climateZone(JsonNode n) {
		return ClimateZone.builder()
				.climateZoneId(id(n, "climateZoneId"))
				.applianceId(id(n, "applianceId"))
				.name(text(n, "name"))
				.zoneIcon(number(n, "zoneIcon"))
				.zoneType(text(n, "zoneType"))
				.activeComfortDemand(text(n, "activeComfortDemand"))
				.zoneMode(text(n, "zoneMode"))
				.controlStrategy(text(n, "controlStrategy"))
				.firePlaceModeActive(bool(n, "firePlaceModeActive"))
				.capabilities(capabilities(n))
				.roomTemperature(number(n, "roomTemperature"))
				.setPoint(number(n, "setPoint"))
				.nextSetpoint(number(n, "nextSetpoint"))
				.nextSwitchTime(time(n, "nextSwitchTime"))
				.setPointMin(number(n, "setPointMin"))
				.setPointMax(number(n, "setPointMax"))
				.currentScheduleSetPoint(number(n, "currentScheduleSetPoint"))
				.activeHeatingClimateTimeProgramNumber(number(n, "activeHeatingClimateTimeProgramNumber"))
				.preHeat(field(n, "preHeat", p -> new PreHeat(bool(p, "enabled"), bool(p, "active"))))
				.temporaryOverride(field(n, "temporaryOverride", t -> new TemporaryOverride(time(t, "endTime"))))
				.build();
	}

	private HotWaterZone hotWaterZone(JsonNode n) {
		return HotWaterZone.builder()
				.hotWaterZoneId(id(n, "hotWaterZoneId"))
				.applianceId(id(n, "applianceId"))
				.name(text(n, "name"))
				.zoneType(text(n, "zoneType"))
				.dhwZoneMode(text(n, "dhwZoneMode"))
				.dhwStatus(text(n, "dhwStatus"))
				.dhwType(text(n, "dhwType"))
				.nextSwitchActivity(text(n, "nextSwitchActivity"))
				.capabilities(capabilities(n))
				.dhwTemperature(number(n, "dhwTemperature"))
				.targetSetpoint(number(n, "targetSetpoint"))
				.reducedSetpoint(number(n, "reducedSetpoint"))
				.comfortSetPoint(number(n, "comfortSetPoint"))
				.setPointMin(number(n, "setPointMin"))
				.setPointMax(number(n, "setPointMax"))
				.setPointRanges(field(n, "setPointRanges", this::ranges))
				.boostDuration(number(n, "boostDuration"))
				.boostModeEndTime(time(n, "boostModeEndTime"))
				.nextSwitchTime(time(n, "nextSwitchTime"))
				.activeDwhTimeProgramNumber(number(n, "activeDwhTimeProgramNumber"))
				.build();
	}

	private OutdoorTemperature outdoor(JsonNode n) {
		return new OutdoorTemperature(text(n, "outdoorTemperatureSource"), number(n, "internetOutdoorTemperature"),
				number(n, "applianceOutdoorTemperature"), bool(n, "utilizeOutdoorTemperature"),
				bool(n, "internetOutdoorTemperatureExpected"), bool(n, "isDayTime"), text(n, "weatherCode"),
				number(n, "cloudOutdoorTemperature"), text(n, "cloudOutdoorTemperatureStatus"));
	}

	private SetPointRanges ranges(JsonNode n) {
		return new SetPointRanges(number(n, "comfortSetpointMin"), number(n, "comfortSetpointMax"),
				number(n, "reducedSetpointMin"), number(n, "reducedSetpointMax"));
	}

	private Period period(JsonNode n) {
		var timestamp = time(n, "timeStamp");
		require(timestamp.value() != null);
		return new Period(timestamp.value(), number(n, "heatingEnergyConsumed"), number(n, "hotWaterEnergyConsumed"),
				number(n, "coolingEnergyConsumed"), number(n, "heatingEnergyDelivered"),
				number(n, "hotWaterEnergyDelivered"), number(n, "coolingEnergyDelivered"));
	}

	private Map<String, RemehaField<Boolean>> capabilities(JsonNode n) {
		require(n.isObject());
		var result = new HashMap<String, RemehaField<Boolean>>();
		for (String name : n.propertyNames()) {
			if (name.startsWith("capability")) {
				result.put(name, bool(n, name));
			}
		}
		return Map.copyOf(result);
	}

	private JsonNode root(byte[] bytes) {
		require(bytes != null && bytes.length > 0 && bytes.length <= MAX_RESPONSE_BYTES);
		var root = mapper.readTree(bytes);
		require(root != null && root.isObject());
		return root;
	}

	private RemehaField<String> text(JsonNode n, String key) {
		return field(n, key, v -> {
			require(v.isString() && v.asString().length() <= MAX_STRING_LENGTH);
			return v.asString();
		});
	}

	private String id(JsonNode n, String key) {
		var value = text(n, key).value();
		require(value != null && !value.isBlank() && value.length() <= 128);
		return value;
	}

	private RemehaField<BigDecimal> number(JsonNode n, String key) {
		return field(n, key, v -> {
			require(v.isNumber());
			var value = new BigDecimal(v.asString());
			require(value.precision() <= MAX_NUMBER_LENGTH && Math.abs((long) value.scale()) <= 1000);
			return value;
		});
	}

	private RemehaField<Boolean> bool(JsonNode n, String key) {
		return field(n, key, v -> {
			require(v.isBoolean());
			return v.booleanValue();
		});
	}

	private RemehaField<RemehaTimestamp> time(JsonNode n, String key) {
		var text = text(n, key);
		return switch (text.presence()) {
			case MISSING -> RemehaField.missing();
			case NULL -> RemehaField.nullValue();
			case PRESENT -> RemehaField.present(RemehaTimestamp.parse(text.value()));
		};
	}

	private <T> RemehaField<T> field(JsonNode parent, String key, Function<JsonNode, T> decode) {
		require(parent.isObject());
		var value = parent.path(key);
		if (value.isMissingNode()) {
			return RemehaField.missing();
		}
		return value.isNull() ? RemehaField.nullValue() : RemehaField.present(decode.apply(value));
	}

	private <T> List<T> list(JsonNode n, int limit, Function<JsonNode, T> decode) {
		require(n.isArray() && n.size() <= limit);
		var result = new ArrayList<T>();
		for (var item : n) {
			require(item.isObject());
			result.add(decode.apply(item));
		}
		return List.copyOf(result);
	}

	private <T> void unique(List<T> identities) {
		require(new HashSet<>(identities).size() == identities.size());
	}

	private <T> T safely(java.util.function.Supplier<T> action) {
		try {
			return action.get();
		} catch (RuntimeException ex) {
			// Do not retain potentially private source values in Jackson/date parsing exceptions.
			throw new InvalidRemehaResponseException();
		}
	}

	private void require(boolean valid) {
		if (!valid) {
			throw new InvalidRemehaResponseException();
		}
	}
}
