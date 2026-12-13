package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Disposable, prefix-owned query fixtures only; never included in the runtime artifact. */
@Transactional
public interface MeasurementReadProbeRepository extends Repository<MeasurementEntity, Long> {
	@Modifying
	@Query(value = """
			INSERT INTO measurement
				(device_id, station_name, measured_at, received_at, temperature,
				humidity, air_pressure, gas_resistance, battery_voltage)
			SELECT CONCAT(:prefix, CASE WHEN seq + :offset < 200001 THEN '00'
				ELSE LPAD(1 + MOD(seq + :offset - 200001, 19), 2, '0') END),
				'fixture', DATE_ADD('2025-01-01 00:00:00', INTERVAL (seq + :offset) SECOND),
				DATE_ADD('2025-01-01 00:00:01.123', INTERVAL (seq + :offset) SECOND),
				18.293, 45.123, 1013.890, 1146.9, 3.75
			FROM seq_0_to_999
			""", nativeQuery = true)
	void seedBatch(@Param("prefix") String prefix, @Param("offset") int offset);

	@Query(value = """
			SELECT id FROM measurement WHERE device_id >= :prefix AND device_id < :upper
			ORDER BY device_id, measured_at LIMIT 500
			""", nativeQuery = true)
	List<Long> ownedIds(@Param("prefix") String prefix, @Param("upper") String upper);

	@Modifying
	@Query(value = "DELETE FROM measurement WHERE id IN (:ids)", nativeQuery = true)
	void deleteOwnedIds(@Param("ids") List<Long> ids);

	@Query(value = "SELECT COUNT(*) FROM measurement WHERE device_id = :device", nativeQuery = true)
	long countSource(@Param("device") String device);

	@Query(value = """
			EXPLAIN FORMAT=JSON SELECT * FROM measurement
			WHERE device_id = :device AND measured_at >= '2025-01-01' AND measured_at < '2025-01-02'
				AND measured_at > '2025-01-01 00:00:10'
			ORDER BY measured_at LIMIT 101
			""", nativeQuery = true)
	String explainHistory(@Param("device") String device);

	@Query(value = """
			EXPLAIN FORMAT=JSON SELECT m.* FROM (
				SELECT device_id, MAX(measured_at) AS measured_at
				FROM measurement WHERE device_id > :after
				GROUP BY device_id ORDER BY device_id LIMIT 101
			) latest JOIN measurement m
				ON m.device_id = latest.device_id AND m.measured_at = latest.measured_at
			ORDER BY m.device_id
			""", nativeQuery = true)
	String explainSources(@Param("after") String after);

	@Query(value = "EXPLAIN FORMAT=JSON " + SpringDataMeasurementRepository.BUCKET_STATISTICS_SQL, nativeQuery = true)
	String explainAggregation(@Param("deviceId") String deviceId, @Param("from") String from,
			@Param("to") String to, @Param("seconds") int seconds, @Param("calendarCode") int calendarCode,
			@Param("cut1") String cut1, @Param("cut2") String cut2, @Param("cut3") String cut3,
			@Param("offset0") int offset0, @Param("offset1") int offset1,
			@Param("offset2") int offset2, @Param("offset3") int offset3);

	@Query(value = "EXPLAIN FORMAT=JSON " + SpringDataMeasurementRepository.CHART_STATISTICS_SQL, nativeQuery = true)
	String explainChart(@Param("deviceId") String deviceId, @Param("from") String from,
			@Param("to") String to, @Param("seconds") int seconds, @Param("calendarCode") int calendarCode,
			@Param("cut1") String cut1, @Param("cut2") String cut2, @Param("cut3") String cut3,
			@Param("offset0") int offset0, @Param("offset1") int offset1,
			@Param("offset2") int offset2, @Param("offset3") int offset3, @Param("gapSeconds") long gapSeconds);
}
