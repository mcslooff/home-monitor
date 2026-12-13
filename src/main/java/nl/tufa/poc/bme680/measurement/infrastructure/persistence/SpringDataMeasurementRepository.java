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

	// UTC arithmetic and Java-supplied zone transitions avoid dependence on MariaDB timezone tables/session zones.
	// SUM stays DECIMAL; averaging/rounding happens once in the framework-free value model.
	String BUCKET_KEYS_SQL = """
			WITH local_values AS (
				SELECT m.*, TIMESTAMPDIFF(SECOND, '1970-01-01', measured_at) +
					CASE WHEN measured_at < :cut1 THEN :offset0
						WHEN measured_at < :cut2 THEN :offset1
						WHEN measured_at < :cut3 THEN :offset2 ELSE :offset3 END AS localSecond
				FROM measurement m
				WHERE device_id = :deviceId AND measured_at >= :from AND measured_at < :to
			), keyed AS (
				SELECT local_values.*, CASE
					WHEN :calendarCode = 0 THEN TIMESTAMPDIFF(SECOND, '1970-01-01', measured_at) DIV :seconds
					WHEN :calendarCode = 1 THEN localSecond DIV 86400
					WHEN :calendarCode = 2 THEN ((localSecond DIV 86400) + 3) DIV 7
					WHEN :calendarCode = 3 THEN CASE WHEN localSecond >= 253402300800 THEN 120000 ELSE
						YEAR(TIMESTAMPADD(SECOND, localSecond, '1970-01-01')) * 12
						+ MONTH(TIMESTAMPADD(SECOND, localSecond, '1970-01-01')) - 1 END
					WHEN :calendarCode = 4 THEN CASE WHEN localSecond >= 253402300800 THEN 40000 ELSE
						YEAR(TIMESTAMPADD(SECOND, localSecond, '1970-01-01')) * 4
						+ (MONTH(TIMESTAMPADD(SECOND, localSecond, '1970-01-01')) - 1) DIV 3 END
					ELSE CASE WHEN localSecond >= 253402300800 THEN 10000 ELSE
						YEAR(TIMESTAMPADD(SECOND, localSecond, '1970-01-01')) END
					END AS bucketKey
				FROM local_values
			)
			""";

	String BUCKET_STATISTICS_FIELDS = """
			SELECT bucketKey, COUNT(*) AS sampleCount,
				DATE_FORMAT(MIN(measured_at), '%Y-%m-%d %H:%i:%s') AS firstAt,
				DATE_FORMAT(MAX(measured_at), '%Y-%m-%d %H:%i:%s') AS lastAt,
				MIN(temperature) AS temperatureMin, MAX(temperature) AS temperatureMax, SUM(temperature) AS temperatureSum,
				MIN(humidity) AS humidityMin, MAX(humidity) AS humidityMax, SUM(humidity) AS humiditySum,
				MIN(air_pressure) AS pressureMin, MAX(air_pressure) AS pressureMax, SUM(air_pressure) AS pressureSum,
				MIN(gas_resistance) AS gasMin, MAX(gas_resistance) AS gasMax, SUM(gas_resistance) AS gasSum,
				MIN(battery_voltage) AS batteryMin, MAX(battery_voltage) AS batteryMax, SUM(battery_voltage) AS batterySum
			""";

	String BUCKET_STATISTICS_SQL = BUCKET_KEYS_SQL + BUCKET_STATISTICS_FIELDS
			+ " FROM keyed GROUP BY bucketKey ORDER BY bucketKey LIMIT 601";

	@Query(value = BUCKET_STATISTICS_SQL, nativeQuery = true)
	List<MeasurementBucketProjection> aggregate(@Param("deviceId") String deviceId, @Param("from") String from,
			@Param("to") String to, @Param("seconds") int seconds, @Param("calendarCode") int calendarCode,
			@Param("cut1") String cut1, @Param("cut2") String cut2, @Param("cut3") String cut3,
			@Param("offset0") int offset0, @Param("offset1") int offset1,
			@Param("offset2") int offset2, @Param("offset3") int offset3);

	// Keep the window-function temporary rows narrow: key/time/previous-time only.
	String BUCKET_GAPS_SQL = BUCKET_KEYS_SQL + """
			, spaced AS (
				SELECT bucketKey, measured_at,
					LAG(measured_at) OVER (PARTITION BY bucketKey ORDER BY measured_at) AS previousTime
				FROM keyed
			)
			SELECT bucketKey, MAX(CASE WHEN TIMESTAMPDIFF(SECOND, previousTime, measured_at) > :gapSeconds
				THEN 1 ELSE 0 END) AS gapWithin
			FROM spaced GROUP BY bucketKey ORDER BY bucketKey LIMIT 601
			""";

	@Query(value = BUCKET_GAPS_SQL, nativeQuery = true)
	List<MeasurementGapProjection> gaps(@Param("deviceId") String deviceId, @Param("from") String from,
			@Param("to") String to, @Param("seconds") int seconds, @Param("calendarCode") int calendarCode,
			@Param("cut1") String cut1, @Param("cut2") String cut2, @Param("cut3") String cut3,
			@Param("offset0") int offset0, @Param("offset1") int offset1,
			@Param("offset2") int offset2, @Param("offset3") int offset3, @Param("gapSeconds") long gapSeconds);

	// Keep the window-function input narrow even when statistics and gaps share a statement.
	// The separate raw-table query then fits within the same three-statement read budget.
	String CHART_STATISTICS_SQL = BUCKET_KEYS_SQL + """
			, spaced AS (
				SELECT bucketKey, measured_at,
					LAG(measured_at) OVER (PARTITION BY bucketKey ORDER BY measured_at) AS previousTime
				FROM keyed
			), gap_flags AS (
				SELECT bucketKey, MAX(CASE WHEN TIMESTAMPDIFF(SECOND, previousTime, measured_at) > :gapSeconds
					THEN 1 ELSE 0 END) AS gapWithin FROM spaced GROUP BY bucketKey
			), statistics AS (
			""" + BUCKET_STATISTICS_FIELDS + """
				FROM keyed GROUP BY bucketKey
			)
			SELECT statistics.*, gap_flags.gapWithin FROM statistics
			JOIN gap_flags ON statistics.bucketKey = gap_flags.bucketKey
			ORDER BY statistics.bucketKey LIMIT 601
			""";

	@Query(value = CHART_STATISTICS_SQL, nativeQuery = true)
	List<MeasurementChartProjection> chartStatistics(@Param("deviceId") String deviceId, @Param("from") String from,
			@Param("to") String to, @Param("seconds") int seconds, @Param("calendarCode") int calendarCode,
			@Param("cut1") String cut1, @Param("cut2") String cut2, @Param("cut3") String cut3,
			@Param("offset0") int offset0, @Param("offset1") int offset1,
			@Param("offset2") int offset2, @Param("offset3") int offset3, @Param("gapSeconds") long gapSeconds);
}
