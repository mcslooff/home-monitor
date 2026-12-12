package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SpringDataMeasurementRepository extends JpaRepository<MeasurementEntity, Long> {
	Optional<MeasurementEntity> findByDeviceIdAndMeasuredAt(String deviceId, LocalDateTime measuredAt);

	@Query(value = """
			SELECT m.* FROM (
				SELECT device_id, MAX(measured_at) AS measured_at
				FROM measurement WHERE device_id > :after
				GROUP BY device_id ORDER BY device_id LIMIT :limit
			) latest JOIN measurement m
				ON m.device_id = latest.device_id AND m.measured_at = latest.measured_at
			ORDER BY m.device_id
			""", nativeQuery = true)
	List<MeasurementEntity> latestSources(@Param("after") String after, @Param("limit") int limit);

	@Query(value = """
			SELECT * FROM measurement WHERE device_id = :deviceId
			ORDER BY measured_at DESC LIMIT 1
			""", nativeQuery = true)
	Optional<MeasurementEntity> latest(@Param("deviceId") String deviceId);

	@Query(value = """
			SELECT COUNT(*) FROM (
				SELECT measured_at FROM measurement
				WHERE device_id = :deviceId AND measured_at >= :from AND measured_at < :to
				LIMIT :limit
			) samples
			""", nativeQuery = true)
	long boundedSampleCount(@Param("deviceId") String deviceId, @Param("from") String from,
			@Param("to") String to, @Param("limit") int limit);

	@Query(value = """
			SELECT * FROM measurement
			WHERE device_id = :deviceId AND measured_at >= :from AND measured_at < :to
				AND (:after IS NULL OR measured_at > :after)
			ORDER BY measured_at LIMIT :limit
			""", nativeQuery = true)
	List<MeasurementEntity> history(@Param("deviceId") String deviceId, @Param("from") String from,
			@Param("to") String to, @Param("after") String after, @Param("limit") int limit);
}
