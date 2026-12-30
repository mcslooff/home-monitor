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
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.core.exc.StreamReadException;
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
import nl.tufa.poc.bme680.remeha.infrastructure.api.InvalidRemehaResponseException.Code;
import nl.tufa.poc.bme680.remeha.infrastructure.api.InvalidRemehaResponseException.Kind;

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
			var appliances = list(root(bytes).path("appliances"), MAX_APPLIANCES, this::appliance, "appliances");
			unique(appliances.stream().map(Appliance::applianceId).toList());
			return new RemehaDashboard(collectedAt, appliances);
		});
	}

	public RemehaEnergyResponse energy(byte[] bytes) {
		return safely(() -> {
			var root = root(bytes);
			var periods = list(root.path("data"), MAX_ENERGY_PERIODS, this::period, "data");
			var identities = periods.stream().map(p -> p.timeStamp().instant()).toList();
			if (new HashSet<>(identities).size() != identities.size()) {
				throw invalid(Code.DUPLICATE_ID, "data", root.path("data"), identities.size(), -1);
			}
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
			climate.value().forEach(z -> {
				if (!id.equals(z.applianceId())) {
					throw invalid(Code.IDENTITY, "applianceId", null, -1, -1);
				}
			});
		}
		if (hotWater.value() != null) {
			unique(hotWater.value().stream().map(HotWaterZone::hotWaterZoneId).toList());
			hotWater.value().forEach(z -> {
				if (!id.equals(z.applianceId())) {
					throw invalid(Code.IDENTITY, "applianceId", null, -1, -1);
				}
			});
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
		if (timestamp.value() == null || timestamp.value().sentinel()) {
			throw invalid(Code.PERIOD_TIMESTAMP, "timeStamp", n.path("timeStamp"), -1, -1);
		}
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
		if (bytes == null || bytes.length == 0 || bytes.length > MAX_RESPONSE_BYTES) {
			throw invalid(Code.BODY_SIZE, "_", null, bytes == null ? -1 : bytes.length, MAX_RESPONSE_BYTES);
		}
		var root = mapper.readTree(bytes);
		if (root == null || !root.isObject()) {
			throw invalid(Code.ROOT_TYPE, "_", root, -1, -1);
		}
		return root;
	}

	private RemehaField<String> text(JsonNode n, String key) {
		return field(n, key, v -> {
			if (!v.isString() || v.asString().length() > MAX_STRING_LENGTH) {
				throw invalid(Code.STRING_TYPE, key, v, -1, MAX_STRING_LENGTH);
			}
			return v.asString();
		});
	}

	private String id(JsonNode n, String key) {
		var value = text(n, key).value();
		if (value == null || value.isBlank() || value.length() > 128) {
			throw invalid(Code.INVALID_ID, key, n.path(key), value == null ? -1 : value.length(), 128);
		}
		return value;
	}

	private RemehaField<BigDecimal> number(JsonNode n, String key) {
		return field(n, key, v -> {
			if (!v.isNumber()) {
				throw invalid(Code.NUMBER_TYPE, key, v, -1, -1);
			}
			var value = new BigDecimal(v.asString());
			if (value.precision() > MAX_NUMBER_LENGTH) {
				throw invalid(Code.NUMBER_PRECISION, key, v, value.precision(), MAX_NUMBER_LENGTH);
			}
			if (Math.abs((long) value.scale()) > 1000) {
				throw invalid(Code.NUMBER_SCALE, key, v, Math.abs((long) value.scale()), 1000);
			}
			return value;
		});
	}

	private RemehaField<Boolean> bool(JsonNode n, String key) {
		return field(n, key, v -> {
			if (!v.isBoolean()) {
				throw invalid(Code.BOOLEAN_TYPE, key, v, -1, -1);
			}
			return v.booleanValue();
		});
	}

	private RemehaField<RemehaTimestamp> time(JsonNode n, String key) {
		var text = text(n, key);
		return switch (text.presence()) {
			case MISSING -> RemehaField.missing();
			case NULL -> RemehaField.nullValue();
			case PRESENT -> {
				try {
					yield RemehaField.present(RemehaTimestamp.parse(text.value()));
				} catch (java.time.DateTimeException | IllegalArgumentException exception) {
					throw invalid(Code.TIMESTAMP, key, n.path(key), -1, -1);
				}
			}
		};
	}

	private <T> RemehaField<T> field(JsonNode parent, String key, Function<JsonNode, T> decode) {
		require(parent.isObject());
		var value = parent.path(key);
		if (value.isMissingNode()) {
			return RemehaField.missing();
		}
		if (value.isNull()) {
			return RemehaField.nullValue();
		}
		try {
			return RemehaField.present(decode.apply(value));
		} catch (InvalidRemehaResponseException failure) {
			throw failure.at(key, kind(value));
		}
	}

	private <T> List<T> list(JsonNode n, int limit, Function<JsonNode, T> decode) {
		return list(n, limit, decode, "_");
	}

	private <T> List<T> list(JsonNode n, int limit, Function<JsonNode, T> decode, String field) {
		if (!n.isArray()) {
			throw invalid(Code.ARRAY_TYPE, field, n, -1, limit);
		}
		if (n.size() > limit) {
			throw invalid(Code.ARRAY_LIMIT, field, n, n.size(), limit);
		}
		var result = new ArrayList<T>();
		for (var item : n) {
			if (!item.isObject()) {
				throw invalid(Code.ITEM_TYPE, field, item, -1, -1);
			}
			result.add(decode.apply(item));
		}
		return List.copyOf(result);
	}

	private <T> void unique(List<T> identities) {
		if (new HashSet<>(identities).size() != identities.size()) {
			throw invalid(Code.DUPLICATE_ID, "_", null, identities.size(), -1);
		}
	}

	private <T> T safely(java.util.function.Supplier<T> action) {
		try {
			return action.get();
		} catch (InvalidRemehaResponseException safe) {
			throw safe;
		} catch (StreamConstraintsException ex) {
			throw invalid(Code.JSON_LIMIT, "_", null, -1, -1);
		} catch (StreamReadException ex) {
			throw invalid(Code.JSON_SYNTAX, "_", null, -1, -1);
		} catch (JacksonException ex) {
			throw invalid(Code.JSON_DOCUMENT, "_", null, -1, -1);
		} catch (RuntimeException ex) {
			// Do not retain potentially private source values in Jackson/date parsing exceptions.
			throw new InvalidRemehaResponseException();
		}
	}

	private InvalidRemehaResponseException invalid(Code code, String field, JsonNode node, long actual, long limit) {
		return new InvalidRemehaResponseException(code, field, kind(node), actual, limit);
	}

	private Kind kind(JsonNode node) {
		if (node == null) {
			return Kind.UNKNOWN;
		}
		if (node.isMissingNode()) {
			return Kind.MISSING;
		}
		if (node.isNull()) {
			return Kind.NULL;
		}
		if (node.isObject()) {
			return Kind.OBJECT;
		}
		if (node.isArray()) {
			return Kind.ARRAY;
		}
		if (node.isString()) {
			return Kind.STRING;
		}
		if (node.isNumber()) {
			return Kind.NUMBER;
		}
		return node.isBoolean() ? Kind.BOOLEAN : Kind.UNKNOWN;
	}

	private void require(boolean valid) {
		if (!valid) {
			throw new InvalidRemehaResponseException();
		}
	}
}
