package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SpringDataWeatherImportControlRepository extends JpaRepository<WeatherImportControlEntity, Long> {
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT c FROM WeatherImportControlEntity c WHERE c.id=1")
	Optional<WeatherImportControlEntity> locked();
}
