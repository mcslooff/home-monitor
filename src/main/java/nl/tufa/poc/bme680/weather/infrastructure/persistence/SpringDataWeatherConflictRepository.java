package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SpringDataWeatherConflictRepository extends JpaRepository<WeatherConflictEntity, Long> {
	boolean existsByObservationIdAndParameterNameAndFingerprint(Long observationId, String parameterName, String fingerprint);
}
