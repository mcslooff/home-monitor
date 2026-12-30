package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;

@Repository
@RequiredArgsConstructor
public class JdbcRemehaCollectionSettingsStore implements RemehaCollectionSettingsStore {
	private final JdbcTemplate jdbc;
	private final PlatformTransactionManager transactions;

	@Override
	public RemehaCollectionSettings current() {
		try {
			return jdbc.query("SELECT * FROM remeha_collection_settings WHERE id=1", (r, i) ->
					new RemehaCollectionSettings(r.getLong("revision"), r.getInt("dashboard_minutes"),
							r.getInt("daily_minutes"), r.getInt("monthly_minutes"), r.getInt("yearly_minutes"),
							r.getInt("processing_delay_minutes"), r.getInt("daily_history_days"),
							r.getInt("monthly_history_months"))).getFirst();
		} catch (RuntimeException failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SETTINGS_READ, failure);
			throw new RemehaAuthFailure(RemehaAuthFailure.Reason.STORAGE);
		}
	}

	@Override
	public void save(RemehaCollectionSettings settings) {
		try {
			var tx = new TransactionTemplate(transactions);
			tx.setTimeout(5);
			tx.execute(status -> {
				// Same lock order as collection: auth -> collection -> settings.
				jdbc.queryForObject("SELECT id FROM remeha_authentication WHERE id=1 FOR UPDATE", Long.class);
				jdbc.queryForObject("SELECT id FROM remeha_collection WHERE id=1 FOR UPDATE", Long.class);
				int changed = jdbc.update("""
						UPDATE remeha_collection_settings SET revision=revision+1,dashboard_minutes=?,daily_minutes=?,
						monthly_minutes=?,yearly_minutes=?,processing_delay_minutes=?,daily_history_days=?,
						monthly_history_months=? WHERE id=1 AND revision=?
						""", settings.dashboardMinutes(), settings.dailyMinutes(), settings.monthlyMinutes(),
						settings.yearlyMinutes(), settings.processingDelayMinutes(), settings.dailyHistoryDays(),
						settings.monthlyHistoryMonths(), settings.revision());
				if (changed != 1) {
					throw new RemehaAuthFailure(RemehaAuthFailure.Reason.STALE);
				}
				// Never shorten a failed-request cooldown, active lease or authentication pause.
				jdbc.update("""
						UPDATE remeha_collection SET next_attempt_ms=succeeded_at_ms+?
						WHERE id=1 AND outcome='SUCCESS' AND lease_owner IS NULL AND succeeded_at_ms IS NOT NULL
						""", settings.dashboardMinutes() * 60000L);
				return null;
			});
		} catch (RemehaAuthFailure failure) {
			throw failure;
		} catch (RuntimeException failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SETTINGS_WRITE, failure);
			throw new RemehaAuthFailure(RemehaAuthFailure.Reason.STORAGE);
		}
	}
}
