package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SpringDataMeasurementRepository extends JpaRepository<MeasurementEntity, Long> {
	Optional<MeasurementEntity> findByDeviceIdAndMeasuredAt(String deviceId, LocalDateTime measuredAt);
}
