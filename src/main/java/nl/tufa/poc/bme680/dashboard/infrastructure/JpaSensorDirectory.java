package nl.tufa.poc.bme680.dashboard.infrastructure;

import java.util.List;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.dashboard.application.SensorDirectory;

@Repository
@RequiredArgsConstructor
public class JpaSensorDirectory implements SensorDirectory {
	private final EntityManager entityManager;

	@Override
	@Transactional(readOnly = true, timeout = 5)
	public List<Sensor> sensors() {
		return entityManager.unwrap(org.hibernate.Session.class).createNativeQuery("""
				SELECT sources.device_id, COALESCE(m.station_name, sources.device_id), m.id
				FROM (
					SELECT device_id FROM mqtt_identity WHERE principal_kind = 'DEVICE'
					UNION
					SELECT device_id FROM measurement GROUP BY device_id
				) sources
				LEFT JOIN measurement m ON m.device_id = sources.device_id
					AND m.measured_at = (SELECT MAX(latest.measured_at) FROM measurement latest
						WHERE latest.device_id = sources.device_id)
				ORDER BY sources.device_id
				""", Object[].class).setTimeout(5).getResultList().stream()
				.map(row -> new Sensor((String) row[0], (String) row[1], row[2] != null)).toList();
	}
}
