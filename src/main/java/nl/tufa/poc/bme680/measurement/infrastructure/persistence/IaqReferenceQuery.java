package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import nl.tufa.poc.bme680.measurement.domain.model.IaqReference;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;

/** Parameterized, indexed UTC ranges in one UNION ALL statement, never raw samples in the JVM. */
final class IaqReferenceQuery {
	private IaqReferenceQuery() { }

	static String sql(int sources) {
		if (sources < 1 || sources > MeasurementReadRepository.SOURCE_PAGE_SIZE) throw new IllegalArgumentException("Invalid IAQ batch size");
		var selects = new ArrayList<String>();
		for (int index = 0; index < sources; index++) {
			selects.add("""
					(SELECT device_id, TIMESTAMPDIFF(HOUR, '1970-01-01', measured_at) AS hour_key,
						SUM(compensated_gas_resistance) AS resistance_sum, COUNT(*) AS sample_count
					FROM measurement FORCE INDEX (uq_measurement_device_time)
					WHERE device_id = :device%s AND measured_at >= :from%s AND measured_at < :to%s
						AND calculation_version = :version%s AND compensated_gas_resistance > 0
					GROUP BY device_id, hour_key)
					""".formatted(index, index, index, index));
		}
		return "SELECT * FROM (" + String.join(" UNION ALL ", selects)
				+ ") iaq_hours ORDER BY device_id, hour_key LIMIT " + (MeasurementReadRepository.SOURCE_PAGE_SIZE * IaqReference.HOURS + 1);
	}

	static Query bind(EntityManager manager, List<IaqReference.Window> windows, boolean explain) {
		Query query = manager.createNativeQuery((explain ? "EXPLAIN FORMAT=JSON " : "") + sql(windows.size()));
		for (int index = 0; index < windows.size(); index++) {
			var window = windows.get(index);
			query.setParameter("device" + index, window.deviceId());
			query.setParameter("from" + index, JpaMeasurementReadRepositoryAdapter.lowerBound(window.from()));
			query.setParameter("to" + index, JpaMeasurementReadRepositoryAdapter.lowerBound(window.end()));
			query.setParameter("version" + index, window.compensationVersion());
		}
		return query.setHint("jakarta.persistence.query.timeout", 2000);
	}

	static List<IaqReference.Hour> read(EntityManager manager, List<IaqReference.Window> windows) {
		List<?> rows = bind(manager, windows, false).getResultList();
		if (rows.size() > windows.size() * IaqReference.HOURS) {
			throw new IllegalStateException("IAQ hourly result exceeded its budget");
		}
		return rows.stream().map(value -> {
			var row = (Object[]) value;
			return new IaqReference.Hour((String) row[0],
					Instant.ofEpochSecond(((Number) row[1]).longValue() * 3600),
					(BigDecimal) row[2], ((Number) row[3]).longValue());
		}).toList();
	}
}
