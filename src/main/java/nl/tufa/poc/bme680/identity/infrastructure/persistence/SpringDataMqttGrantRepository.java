package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import nl.tufa.poc.bme680.identity.domain.model.MqttGrant.Permission;

public interface SpringDataMqttGrantRepository extends JpaRepository<MqttGrantEntity, MqttGrantId> {
	List<MqttGrantEntity> findByIdIdentityIdOrderByIdTopicAscIdPermissionAsc(long identityId);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("DELETE FROM MqttGrantEntity g WHERE g.id.identityId = :identityId")
	void deleteOwnedGrants(@Param("identityId") long identityId);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			DELETE FROM MqttGrantEntity g
			WHERE g.id.identityId = :identityId AND g.id.topic = :topic AND g.id.permission = :permission
			""")
	void deleteExactGrant(@Param("identityId") long identityId, @Param("topic") String topic,
			@Param("permission") Permission permission);
}
