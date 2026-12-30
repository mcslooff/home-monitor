package nl.tufa.poc.bme680.remeha.infrastructure.api;

import java.util.Set;

/** Does not retain parser causes, source values or response bodies. */
public final class InvalidRemehaResponseException extends RuntimeException {
	public enum Code { BODY_SIZE, ROOT_TYPE, STRING_TYPE, NUMBER_TYPE, NUMBER_PRECISION, NUMBER_SCALE, BOOLEAN_TYPE,
		INVALID_ID, TIMESTAMP, PERIOD_TIMESTAMP, ARRAY_TYPE, ARRAY_LIMIT, ITEM_TYPE, DUPLICATE_ID, IDENTITY,
		JSON_SYNTAX, JSON_LIMIT, JSON_DOCUMENT, DOMAIN_VALUE }
	public enum Kind { UNKNOWN, MISSING, NULL, OBJECT, ARRAY, STRING, NUMBER, BOOLEAN }
	private static final Set<String> FIELDS = Set.of("appliances", "data", "applianceId", "climateZoneId", "hotWaterZoneId",
			"startDateTimeUsed", "endDateTimeUsed", "timeStamp", "currentTimestamp", "startTime", "endTime", "nextSwitchTime",
			"heatingEnergyConsumed", "hotWaterEnergyConsumed", "coolingEnergyConsumed",
			"heatingEnergyDelivered", "hotWaterEnergyDelivered", "coolingEnergyDelivered",
			"climateZones", "hotWaterZones", "internetConnectedGateways", "waterPressure", "roomTemperature",
			"setPoint", "nextSetpoint", "gasCalorificValue", "targetSetpoint", "dhwTemperature");
	private final Code code;
	private final String field;
	private final Kind kind;
	private final long actual;
	private final long limit;

	public InvalidRemehaResponseException() {
		this(Code.DOMAIN_VALUE, "_", Kind.UNKNOWN, -1, -1);
	}

	InvalidRemehaResponseException(Code code, String field, Kind kind, long actual, long limit) {
		super("Invalid or oversized Remeha API response");
		this.code = java.util.Objects.requireNonNull(code);
		this.field = FIELDS.contains(field) ? field : field.equals("CAPABILITY") || field.startsWith("capability") ? "CAPABILITY" : "OTHER";
		this.kind = java.util.Objects.requireNonNull(kind);
		this.actual = actual;
		this.limit = limit;
	}

	InvalidRemehaResponseException at(String key, Kind actualKind) {
		return new InvalidRemehaResponseException(code, field.equals("OTHER") ? key : field,
				kind == Kind.UNKNOWN ? actualKind : kind, actual, limit);
	}

	public Code code() {
		return code;
	}

	public String field() {
		return field;
	}

	public Kind kind() {
		return kind;
	}

	public long actual() {
		return actual;
	}

	public long limit() {
		return limit;
	}
}
