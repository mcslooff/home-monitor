package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SpringDataHttpUserReservationRepository extends JpaRepository<HttpUserReservationEntity, String> {
	@Modifying(flushAutomatically = true)
	@Query(value = "INSERT INTO http_user_reservation (username) VALUES (:username)", nativeQuery = true)
	void reserve(@Param("username") String username);
}
