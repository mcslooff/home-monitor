package nl.tufa.poc.bme680.services;

import java.math.BigDecimal;
import java.time.Instant;

import org.springframework.stereotype.Service;

import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.controller.dto.MeasurementValueDto;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementException;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;

/** Shared wire normalization, after transport-specific source binding. */
@Service
public class Bme680Mapper {
	public Measurement map(Bme680MeasurementDto dto, Instant receivedAt) {
		required(dto, "measurement payload");
		var station = required(dto.getStation(), "station");
		var power = required(station.getPower(), "station.power");
		var values = required(dto.getMeasurement(), "measurement");
		try {
			return Measurement.builder()
					.deviceId(station.getId() == null || station.getId().isBlank() ? station.getName() : station.getId())
					.stationName(station.getName())
					.measuredAt(Instant.ofEpochSecond(required(dto.getTimestamp(), "timestamp")))
					.receivedAt(receivedAt)
					.temperature(value(values.getTemperature(), "C", "temperature"))
					.humidity(value(values.getHumidity(), "%", "humidity"))
					.airPressure(value(values.getAirPressure(), "hPa", "airPressure"))
					.gasResistance(value(values.getGasResistance(), "kOhm", "gasResistance"))
					.batteryVoltage(required(power.getVoltage(), "station.power.voltage"))
					.build();
		} catch (IllegalArgumentException exception) {
			throw new InvalidMeasurementException(exception.getMessage());
		}
	}

	private static BigDecimal value(MeasurementValueDto dto, String unit, String field) {
		required(dto, field);
		if (dto.getUnit() != null && !unit.equals(dto.getUnit())) {
			throw new InvalidMeasurementException(field + ".unit must be " + unit);
		}
		return required(dto.getValue(), field + ".value");
	}

	private static <T> T required(T value, String field) {
		if (value == null) {
			throw new InvalidMeasurementException(field + " is required");
		}
		return value;
	}
}
