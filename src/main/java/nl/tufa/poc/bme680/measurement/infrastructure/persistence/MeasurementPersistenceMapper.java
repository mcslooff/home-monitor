package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import nl.tufa.poc.bme680.measurement.domain.model.Measurement;

final class MeasurementPersistenceMapper {
	private MeasurementPersistenceMapper() {
	}

	static MeasurementEntity toEntity(Measurement measurement) {
		return new MeasurementEntity(null, measurement.deviceId(), measurement.stationName(),
				LocalDateTime.ofInstant(measurement.measuredAt(), ZoneOffset.UTC),
				LocalDateTime.ofInstant(measurement.receivedAt(), ZoneOffset.UTC),
				measurement.temperature(), measurement.humidity(), measurement.airPressure(),
				measurement.gasResistance(), measurement.batteryVoltage());
	}

	static Measurement toDomain(MeasurementEntity entity) {
		return new Measurement(entity.getDeviceId(), entity.getStationName(),
				entity.getMeasuredAt().toInstant(ZoneOffset.UTC), entity.getReceivedAt().toInstant(ZoneOffset.UTC),
				entity.getTemperature(), entity.getHumidity(), entity.getAirPressure(),
				entity.getGasResistance(), entity.getBatteryVoltage());
	}
}
