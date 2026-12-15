package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SpringDataWeatherObservationRepository extends JpaRepository<WeatherObservationEntity, Long> {
	@Modifying
	@Query(value = """
			INSERT IGNORE INTO weather_observation(provider, collection_name, station_id, station_name, latitude,
				longitude, contract_version, measured_at, received_at, readings)
			VALUES ('KNMI', '10-minute-in-situ-meteorological-observations', '0-20000-0-06344',
				'Rotterdam Airport', 51.960600, 4.446900, 1, :measured, :received, '{}')
			""", nativeQuery = true)
	void ensureRow(@Param("measured") LocalDateTime measured, @Param("received") LocalDateTime received);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			SELECT w FROM WeatherObservationEntity w WHERE w.provider='KNMI'
				AND w.collection='10-minute-in-situ-meteorological-observations'
				AND w.stationId='0-20000-0-06344' AND w.measuredAt=:measured
			""")
	Optional<WeatherObservationEntity> lockRow(@Param("measured") LocalDateTime measured);

	@Query("""
			SELECT w FROM WeatherObservationEntity w WHERE w.provider='KNMI'
				AND w.collection='10-minute-in-situ-meteorological-observations'
				AND w.stationId='0-20000-0-06344' AND w.measuredAt=:measured
			""")
	Optional<WeatherObservationEntity> findRow(@Param("measured") LocalDateTime measured);

	@Query(value = """
			SELECT * FROM weather_observation WHERE provider='KNMI'
				AND collection_name='10-minute-in-situ-meteorological-observations'
				AND station_id='0-20000-0-06344' ORDER BY measured_at DESC LIMIT 1
			""", nativeQuery = true)
	Optional<WeatherObservationEntity> latest();

	@Query(value = """
			SELECT * FROM weather_observation WHERE provider='KNMI'
				AND collection_name='10-minute-in-situ-meteorological-observations'
				AND station_id='0-20000-0-06344' AND measured_at >= :from AND measured_at < :to
				AND (:after IS NULL OR measured_at > :after) ORDER BY measured_at LIMIT :limit
			""", nativeQuery = true)
	List<WeatherObservationEntity> history(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
			@Param("after") LocalDateTime after, @Param("limit") int limit);
}
