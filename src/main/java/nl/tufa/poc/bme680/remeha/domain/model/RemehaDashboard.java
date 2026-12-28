package nl.tufa.poc.bme680.remeha.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import lombok.Builder;

/**
 * Read-only dashboard contract. Component spelling follows the upstream JSON.
 * Status strings deliberately remain open; capability flags are not inferred.
 */
public record RemehaDashboard(Instant collectedAt, List<Appliance> appliances) {
	public RemehaDashboard {
		Objects.requireNonNull(collectedAt);
		appliances = List.copyOf(appliances);
	}

	@Builder
	public record Appliance(
			String applianceId,
			RemehaField<Boolean> applianceOnline,
			RemehaField<String> applianceConnectionStatus,
			RemehaField<String> applianceType,
			RemehaField<String> pairingStatus,
			RemehaField<String> houseName,
			RemehaField<String> errorStatus,
			RemehaField<String> activeThermalMode,
			RemehaField<String> operatingMode,
			RemehaField<OutdoorTemperature> outdoorTemperatureInformation,
			RemehaField<RemehaTimestamp> currentTimestamp,
			RemehaField<HolidaySchedule> holidaySchedule,
			RemehaField<String> autoFillingMode,
			RemehaField<AutoFilling> autoFilling,
			RemehaField<BigDecimal> waterPressure,
			RemehaField<Boolean> waterPressureOK,
			Map<String, RemehaField<Boolean>> capabilities,
			RemehaField<Boolean> hasOverwrittenActivityNames,
			RemehaField<BigDecimal> gasCalorificValue,
			RemehaField<Boolean> isActive,
			RemehaField<List<HotWaterZone>> hotWaterZones,
			RemehaField<List<ClimateZone>> climateZones) {
		public Appliance {
			requireId(applianceId);
			capabilities = Map.copyOf(capabilities);
			hotWaterZones = immutableList(hotWaterZones);
			climateZones = immutableList(climateZones);
		}
	}

	@Builder
	public record ClimateZone(
			String climateZoneId, String applianceId,
			RemehaField<String> name,
			RemehaField<BigDecimal> zoneIcon,
			RemehaField<String> zoneType,
			RemehaField<String> activeComfortDemand,
			RemehaField<String> zoneMode,
			RemehaField<String> controlStrategy,
			RemehaField<Boolean> firePlaceModeActive,
			Map<String, RemehaField<Boolean>> capabilities,
			RemehaField<BigDecimal> roomTemperature,
			RemehaField<BigDecimal> setPoint,
			RemehaField<BigDecimal> nextSetpoint,
			RemehaField<RemehaTimestamp> nextSwitchTime,
			RemehaField<BigDecimal> setPointMin,
			RemehaField<BigDecimal> setPointMax,
			RemehaField<BigDecimal> currentScheduleSetPoint,
			RemehaField<BigDecimal> activeHeatingClimateTimeProgramNumber,
			RemehaField<PreHeat> preHeat,
			RemehaField<TemporaryOverride> temporaryOverride) {
		public ClimateZone {
			requireId(climateZoneId);
			requireId(applianceId);
			capabilities = Map.copyOf(capabilities);
		}
	}

	@Builder
	public record HotWaterZone(
			String hotWaterZoneId, String applianceId,
			RemehaField<String> name,
			RemehaField<String> zoneType,
			RemehaField<String> dhwZoneMode,
			RemehaField<String> dhwStatus,
			RemehaField<String> dhwType,
			RemehaField<String> nextSwitchActivity,
			Map<String, RemehaField<Boolean>> capabilities,
			RemehaField<BigDecimal> dhwTemperature,
			RemehaField<BigDecimal> targetSetpoint,
			RemehaField<BigDecimal> reducedSetpoint,
			RemehaField<BigDecimal> comfortSetPoint,
			RemehaField<BigDecimal> setPointMin,
			RemehaField<BigDecimal> setPointMax,
			RemehaField<SetPointRanges> setPointRanges,
			RemehaField<BigDecimal> boostDuration,
			RemehaField<RemehaTimestamp> boostModeEndTime,
			RemehaField<RemehaTimestamp> nextSwitchTime,
			RemehaField<BigDecimal> activeDwhTimeProgramNumber) {
		public HotWaterZone {
			requireId(hotWaterZoneId);
			requireId(applianceId);
			capabilities = Map.copyOf(capabilities);
		}
	}

	public record OutdoorTemperature(
			RemehaField<String> outdoorTemperatureSource,
			RemehaField<BigDecimal> internetOutdoorTemperature,
			RemehaField<BigDecimal> applianceOutdoorTemperature,
			RemehaField<Boolean> utilizeOutdoorTemperature,
			RemehaField<Boolean> internetOutdoorTemperatureExpected,
			RemehaField<Boolean> isDayTime,
			RemehaField<String> weatherCode,
			RemehaField<BigDecimal> cloudOutdoorTemperature,
			RemehaField<String> cloudOutdoorTemperatureStatus) { }

	public record HolidaySchedule(RemehaField<RemehaTimestamp> startTime,
			RemehaField<RemehaTimestamp> endTime, RemehaField<Boolean> active) { }

	public record AutoFilling(RemehaField<String> mode, RemehaField<String> status) { }

	public record PreHeat(RemehaField<Boolean> enabled, RemehaField<Boolean> active) { }

	public record TemporaryOverride(RemehaField<RemehaTimestamp> endTime) { }

	public record SetPointRanges(RemehaField<BigDecimal> comfortSetpointMin,
			RemehaField<BigDecimal> comfortSetpointMax, RemehaField<BigDecimal> reducedSetpointMin,
			RemehaField<BigDecimal> reducedSetpointMax) { }

	private static <T> RemehaField<List<T>> immutableList(RemehaField<List<T>> field) {
		Objects.requireNonNull(field);
		return field.presence() == RemehaField.Presence.PRESENT
				? RemehaField.present(List.copyOf(field.value())) : field;
	}

	private static void requireId(String id) {
		if (id == null || id.isBlank()) {
			throw new IllegalArgumentException("Missing Remeha identity");
		}
	}
}
