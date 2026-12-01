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

import nl.tufa.poc.bme680.measurement.application.MeasurementTimePolicy;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;

@Repository
public class JpaMeasurementRepositoryAdapter implements MeasurementRepository {
	private final SpringDataMeasurementRepository measurements;
	private final TransactionTemplate writes;
	private final TransactionTemplate reads;
	private final MeasurementTimePolicy timePolicy;

	public JpaMeasurementRepositoryAdapter(SpringDataMeasurementRepository measurements,
			PlatformTransactionManager transactions, MeasurementTimePolicy timePolicy) {
		this.measurements = measurements;
		this.timePolicy = timePolicy;
		writes = new TransactionTemplate(transactions);
		writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		reads = new TransactionTemplate(transactions);
		reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		reads.setReadOnly(true);
	}

	@Override
	public StoreResult store(Measurement measurement) {
		timePolicy.validate(measurement.measuredAt(), measurement.receivedAt());
		try {
			return writes.execute(status -> {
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
		return reads.execute(status -> measurements.findByDeviceIdAndMeasuredAt(
				deviceId, LocalDateTime.ofInstant(measuredAt, ZoneOffset.UTC))
				.map(MeasurementPersistenceMapper::toDomain));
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
