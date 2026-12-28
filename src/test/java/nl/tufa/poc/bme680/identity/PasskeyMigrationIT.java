package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.security.WebSecurity;

@ExtendWith(DatabaseFixtureExtension.class)
class PasskeyMigrationIT {
	@TempDir
	private java.nio.file.Path legacy;

	@Test
	void testV11UpgradeIsAdditiveAndOlderFlywayStillAcceptsSchema(DatabaseFixture database) throws Exception {
		assertTrue(database.isDisposable(), "Migration proof requires a disposable database");
		Flyway.configure().dataSource(database.dataSource()).target("11").load().migrate();
		try (var connection = database.dataSource().getConnection()) {
			try (var statement = connection.prepareStatement("""
					INSERT INTO http_user (username, password_hash, enabled, session_revision) VALUES (?, ?, TRUE, 7)
					""")) {
				statement.setString(1, "migration-owner");
				statement.setString(2, new WebSecurity().passwordEncoder().encode("disposable-migration-secret"));
				statement.executeUpdate();
			}
			try (var statement = connection.createStatement()) {
				statement.executeUpdate("INSERT INTO http_user_role (user_id, role) SELECT id, 'USER' FROM http_user");
				statement.executeUpdate("""
						INSERT INTO mqtt_identity (username, password_hash, enabled, principal_kind)
						SELECT 'migration-mqtt', password_hash, TRUE, 'SERVICE' FROM http_user
						""");
				statement.executeUpdate("""
						INSERT INTO mqtt_grant (identity_id, topic, permission)
						SELECT id, 'sensors/migration/measur', 'SUBSCRIBE' FROM mqtt_identity
						""");
				statement.executeUpdate("""
						INSERT INTO measurement (device_id, station_name, measured_at, received_at,
						temperature, humidity, air_pressure, gas_resistance, battery_voltage)
						VALUES ('migration-device', 'migration-station', '2026-12-24 10:00:00',
						'2026-12-24 10:00:01.123', 20.25, 50, 1013.25, 10, 4)
						""");
			}
			var before = snapshots(connection);
			assertEquals(3, database.flyway().migrate().migrationsExecuted);
			assertEquals(before, snapshots(connection));
			assertEquals(0, database.flyway().migrate().migrationsExecuted);
			database.flyway().validate();
			// A temporary migration resource directory represents the prior V11 artifact.
			var resources = java.nio.file.Path.of("src/main/resources/db/migration");
			try (var files = java.nio.file.Files.list(resources)) {
				var sources = files.filter(path -> path.getFileName().toString()
						.matches("V([1-9]|10|11)__.*\\.sql")).toList();
				assertEquals(11, sources.size());
				for (var source : sources) {
					java.nio.file.Files.copy(source, legacy.resolve(source.getFileName()));
				}
			}
			var previous = Flyway.configure().dataSource(database.dataSource())
					.locations("filesystem:" + legacy).cleanDisabled(true).load();
			previous.validate();
			assertEquals(0, previous.migrate().migrationsExecuted);
		}
	}

	private static List<List<List<String>>> snapshots(Connection connection) throws Exception {
		var tables = new ArrayList<List<List<String>>>();
		for (String table : List.of("http_user", "http_user_role", "mqtt_identity", "mqtt_grant", "measurement",
				"user_administration_lock", "mqtt_administration_lock")) {
			var data = new ArrayList<List<String>>();
			try (var statement = connection.createStatement();
					var rows = statement.executeQuery("SELECT * FROM " + table + " ORDER BY 1")) {
				while (rows.next()) {
					var row = new ArrayList<String>();
					for (int column = 1; column <= rows.getMetaData().getColumnCount(); column++) {
						row.add(rows.getString(column));
					}
					data.add(row);
				}
			}
			tables.add(data);
		}
		return tables;
	}
}
