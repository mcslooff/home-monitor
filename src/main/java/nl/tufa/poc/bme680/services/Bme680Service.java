package nl.tufa.poc.bme680.services;

import java.time.Clock;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementException;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementTimeException;
import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;
import nl.tufa.poc.bme680.measurement.application.StoreMeasurement;
import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;

@Slf4j
@Service
@RequiredArgsConstructor
public class Bme680Service {
	private final Bme680Mapper mapper;
	private final MeasurementTimePolicy timePolicy;
	private final Clock clock;
	private final StoreMeasurement storage;

	public StoreResult registerMeasurement(Bme680MeasurementDto dto) {
		return registerMeasurement(dto, false);
	}

	public StoreResult registerMqttMeasurement(Bme680MeasurementDto dto) {
		return registerMeasurement(dto, true);
	}

	private StoreResult registerMeasurement(Bme680MeasurementDto dto, boolean mqtt) {
		var receivedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		try {
			timePolicy.validateEpochSeconds(dto == null ? null : dto.getTimestamp(), receivedAt);
			var measurement = mapper.map(dto, receivedAt);
			try {
				var result = mqtt ? storage.storeMqtt(measurement) : storage.store(measurement);
				log.info("Measurement outcome={} deviceId={} measuredAt={}",
						result.name().toLowerCase(java.util.Locale.ROOT), measurement.deviceId(), measurement.measuredAt());
				return result;
			} catch (MeasurementStorageException exception) {
				log.warn("Measurement outcome=storage_failed reason={} deviceId={} measuredAt={}",
						exception.getReason(), measurement.deviceId(), measurement.measuredAt());
				throw exception;
			}
		} catch (InvalidMeasurementException | InvalidMeasurementTimeException exception) {
			log.warn("Measurement outcome=rejected reason={}", exception.getMessage());
			throw exception;
		}
	}
}
