package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;

final class MeasurementPersistenceMapper {
	private MeasurementPersistenceMapper() {
	}

	static MeasurementEntity toEntity(Measurement measurement) {
		return MeasurementEntity.builder()
				.deviceId(measurement.deviceId())
				.stationName(measurement.stationName())
				.measuredAt(LocalDateTime.ofInstant(measurement.measuredAt(), ZoneOffset.UTC))
				.receivedAt(LocalDateTime.ofInstant(measurement.receivedAt(), ZoneOffset.UTC))
				.temperature(measurement.temperature())
				.humidity(measurement.humidity())
				.airPressure(measurement.airPressure())
				.gasResistance(measurement.gasResistance())
				.batteryVoltage(measurement.batteryVoltage())
				.calculated(StoredAirProperties.from(AirProperties.from(measurement).stored()))
				.build();
	}

	static Measurement toDomain(MeasurementEntity entity) {
		return Measurement.builder()
				.deviceId(entity.getDeviceId())
				.stationName(entity.getStationName())
				.measuredAt(entity.getMeasuredAt().toInstant(ZoneOffset.UTC))
				.receivedAt(entity.getReceivedAt().toInstant(ZoneOffset.UTC))
				.temperature(entity.getTemperature())
				.humidity(entity.getHumidity())
				.airPressure(entity.getAirPressure())
				.gasResistance(entity.getGasResistance())
				.batteryVoltage(entity.getBatteryVoltage())
				.calculated(entity.getCalculated() == null ? null : entity.getCalculated().toDomain())
				.build();
	}
}
