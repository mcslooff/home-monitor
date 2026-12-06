package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SpringDataMqttIdentityReservationRepository extends JpaRepository<MqttIdentityReservationEntity, String> {
	boolean existsByDeviceId(String deviceId);

	@Modifying(flushAutomatically = true)
	@Query(value = "INSERT INTO mqtt_identity_reservation (username, device_id) VALUES (:username, :deviceId)", nativeQuery = true)
	void reserve(@Param("username") String username, @Param("deviceId") String deviceId);
}
