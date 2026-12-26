package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.ZoneOffset;
import java.util.ArrayList;

import javax.sql.DataSource;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;

/** Maintenance-window migration: committed keyset batches before any application ingress starts. */
@Slf4j
@RequiredArgsConstructor
public final class AirPropertiesBackfill {
	public static final int BATCH_SIZE = 250;
	private final DataSource dataSource;

	public void run() throws SQLException {
		while (!Thread.currentThread().isInterrupted()) {
			if (!runBatch()) {
				log.info("Measurement calculation backfill version {} complete", AirProperties.CALCULATION_VERSION);
				return;
			}
		}
		throw new SQLException("Measurement calculation backfill interrupted; resume on restart");
	}

	/** Checkpoint and derived updates commit together; a failed batch leaves neither behind. */
	public boolean runBatch() throws SQLException {
		try (var connection = dataSource.getConnection()) {
			connection.setAutoCommit(false);
			try {
				boolean more = batch(connection);
				connection.commit();
				return more;
			} catch (SQLException | RuntimeException failure) {
				try {
					connection.rollback();
				} catch (SQLException rollback) {
					failure.addSuppressed(rollback);
				}
				throw failure;
			}
		}
	}

	private boolean batch(Connection connection) throws SQLException {
		long last;
		try (var checkpoint = connection.prepareStatement(
				"SELECT last_id, completed FROM measurement_calculation_backfill WHERE version = ? FOR UPDATE NOWAIT")) {
			checkpoint.setQueryTimeout(30);
			checkpoint.setInt(1, AirProperties.CALCULATION_VERSION);
			try (var result = checkpoint.executeQuery()) {
				if (!result.next()) {
					throw new SQLException("Missing measurement backfill checkpoint");
				}
				if (result.getBoolean("completed")) {
					return false;
				}
				last = result.getLong("last_id");
			}
		}
		var rows = new ArrayList<Pending>();
		int selected = 0;
		try (var select = connection.prepareStatement("SELECT * FROM measurement WHERE id > ? ORDER BY id LIMIT ?")) {
			select.setQueryTimeout(30);
			select.setLong(1, last);
			select.setInt(2, BATCH_SIZE);
			try (var result = select.executeQuery()) {
				while (result.next()) {
					selected++;
					last = result.getLong("id");
					if (result.getObject("calculation_version") == null) {
						var row = new Measurement(result.getString("device_id"), result.getString("station_name"),
								result.getTimestamp("measured_at", utc()).toInstant(),
								result.getTimestamp("received_at", utc()).toInstant(),
								result.getBigDecimal("temperature"), result.getBigDecimal("humidity"),
								result.getBigDecimal("air_pressure"), result.getBigDecimal("gas_resistance"),
								result.getBigDecimal("battery_voltage"));
						rows.add(new Pending(last, AirProperties.from(row).stored()));
					}
				}
			}
		}
		try (var update = connection.prepareStatement("""
				UPDATE measurement SET wet_bulb_temperature=?, dew_point_temperature=?, moist_air_enthalpy=?,
					absolute_humidity=?, vapor_pressure_deficit=?, humidex=?, wbgt_shade=?, degree_of_saturation=?,
					compensated_gas_resistance=?, calculation_version=?
				WHERE id=? AND calculation_version IS NULL
				""")) {
			update.setQueryTimeout(30);
			for (var pending : rows) {
				var value = pending.value();
				update.setBigDecimal(1, value.wetBulb());
				update.setBigDecimal(2, value.dewPoint());
				update.setBigDecimal(3, value.enthalpy());
				update.setBigDecimal(4, value.absoluteHumidity());
				update.setBigDecimal(5, value.vaporPressureDeficit());
				update.setBigDecimal(6, value.humidex());
				update.setBigDecimal(7, value.wbgtShade());
				update.setBigDecimal(8, value.saturationDegree());
				update.setBigDecimal(9, value.compensatedGasResistance());
				update.setInt(10, value.version());
				update.setLong(11, pending.id());
				update.addBatch();
			}
			update.executeBatch();
		}
		try (var checkpoint = connection.prepareStatement("""
				UPDATE measurement_calculation_backfill SET last_id=?, processed_rows=processed_rows+?, completed=?
				WHERE version=?
				""")) {
			checkpoint.setQueryTimeout(30);
			checkpoint.setLong(1, last);
			checkpoint.setInt(2, rows.size());
			checkpoint.setBoolean(3, selected < BATCH_SIZE);
			checkpoint.setInt(4, AirProperties.CALCULATION_VERSION);
			checkpoint.executeUpdate();
		}
		log.info("Measurement calculation backfill version {}: checkpoint {}, {} calculated rows in batch",
				AirProperties.CALCULATION_VERSION, last, rows.size());
		return selected == BATCH_SIZE;
	}

	private static java.util.Calendar utc() {
		return java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone(ZoneOffset.UTC));
	}

	private record Pending(long id, AirProperties value) { }
}
