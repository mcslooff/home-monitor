package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;

@Repository
@RequiredArgsConstructor
public class JpaMeasurementRepositoryAdapter implements MeasurementRepository {
	private final SpringDataMeasurementRepository measurements;
	private final PlatformTransactionManager transactions;
	private final MeasurementTimePolicy timePolicy;

	@Override
	public StoreResult store(Measurement measurement) {
		timePolicy.validate(measurement.measuredAt(), measurement.receivedAt());
		try {
			return transaction(false).execute(status -> {
				measurements.saveAndFlush(MeasurementPersistenceMapper.toEntity(measurement));
				return StoreResult.STORED;
			});
		} catch (DataIntegrityViolationException exception) {
			if (!isMeasurementKeyConflict(exception)) {
				throw exception;
			}
			// The failed insert has rolled back. Do not query its rollback-only transaction.
			var existing = find(measurement.deviceId(), measurement.measuredAt());
			if (existing.isEmpty()) {
				throw exception;
			}
			return existing.get().hasSameReadings(measurement) ? StoreResult.DUPLICATE : StoreResult.CONFLICT;
		}
	}

	@Override
	public Optional<Measurement> find(String deviceId, Instant measuredAt) {
		return transaction(true).execute(status -> measurements.findByDeviceIdAndMeasuredAt(
				deviceId, LocalDateTime.ofInstant(measuredAt, ZoneOffset.UTC))
				.map(MeasurementPersistenceMapper::toDomain));
	}

	private TransactionTemplate transaction(boolean readOnly) {
		var transaction = new TransactionTemplate(transactions);
		transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		transaction.setReadOnly(readOnly);
		transaction.setTimeout(2);
		return transaction;
	}

	private static boolean isMeasurementKeyConflict(Throwable exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException violation
					&& violation.getErrorCode() == 1062
					&& "uq_measurement_device_time".equals(violation.getConstraintName())) {
				return true;
			}
		}
		return false;
	}
}
