package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.math.BigDecimal;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Test-only storage constraints/metadata probes; never packaged in the application. */
@Transactional
public interface MeasurementConstraintProbeRepository extends Repository<MeasurementEntity, Long> {
	@Modifying
	@Query(value = """
			INSERT INTO measurement
			(device_id, station_name, measured_at, received_at, temperature,
			 humidity, air_pressure, gas_resistance, battery_voltage)
			VALUES (:device, :station, '2026-11-22 14:40:59', '2026-12-01 17:40:20.934',
			 :temperature, :humidity, 1013.890, 1146.9, :voltage)
			""", nativeQuery = true)
	void insert(@Param("device") String device, @Param("station") String station,
			@Param("temperature") BigDecimal temperature, @Param("humidity") BigDecimal humidity,
			@Param("voltage") BigDecimal voltage);

	@Modifying
	@Query(value = """
			UPDATE measurement SET measured_at = :measured, received_at = :received
			WHERE device_id = :device
			""", nativeQuery = true)
	void setTimes(@Param("device") String device, @Param("measured") String measured,
			@Param("received") String received);

	@Modifying
	@Query(value = "DELETE FROM measurement WHERE device_id LIKE :prefix", nativeQuery = true)
	void deleteOwnedMeasurements(@Param("prefix") String prefix);

	@Query(value = "SELECT COUNT(*) FROM measurement WHERE device_id LIKE :prefix", nativeQuery = true)
	long countOwnedMeasurements(@Param("prefix") String prefix);

	@Query(value = """
			SELECT CONCAT(CAST(measured_at AS CHAR), '|', CAST(received_at AS CHAR))
			FROM measurement WHERE device_id = :device
			""", nativeQuery = true)
	String storedTimes(@Param("device") String device);

	@Modifying
	@Query(value = "SET SESSION time_zone = :zone", nativeQuery = true)
	void setSessionTimeZone(@Param("zone") String zone);

	@Query(value = "SELECT @@session.time_zone", nativeQuery = true)
	String sessionTimeZone();

	@Query(value = """
			SELECT CONCAT(@@session.innodb_lock_wait_timeout, '|', @@session.lock_wait_timeout,
			 '|', @@session.max_statement_time)
			""", nativeQuery = true)
	String sessionTimeouts();

	@Query(value = "SELECT SLEEP(5)", nativeQuery = true)
	Integer slowStatement();

	@Query(value = """
			SELECT COUNT(*) FROM information_schema.COLUMNS
			WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'measurement'
			AND DATA_TYPE = 'decimal' AND NUMERIC_PRECISION = 20 AND NUMERIC_SCALE = 6
			AND IS_NULLABLE = 'NO'
			""", nativeQuery = true)
	long exactDecimalColumnCount();

	@Query(value = """
			SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
			WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'measurement'
			""", nativeQuery = true)
	long indexCount();

	@Query(value = """
			SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
			WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'measurement'
			AND CONSTRAINT_TYPE = 'FOREIGN KEY'
			""", nativeQuery = true)
	long foreignKeyCount();
}
