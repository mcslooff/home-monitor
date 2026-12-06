package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SpringDataMqttIdentityRepository extends JpaRepository<MqttIdentityEntity, Long> {
	@Query(value = "SELECT EXISTS (SELECT 1 FROM measurement WHERE device_id = :deviceId)", nativeQuery = true)
	long hasDeviceHistory(@Param("deviceId") String deviceId);

	Optional<MqttIdentityEntity> findByUsername(String username);

	Optional<MqttIdentityEntity> findByDeviceId(String deviceId);

	List<MqttIdentityEntity> findAllByOrderByIdAsc();
}
