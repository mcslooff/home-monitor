package nl.tufa.poc.bme680.remeha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.infrastructure.persistence.JdbcRemehaCollectionSettingsStore;

@Timeout(120)
@ExtendWith(DatabaseFixtureExtension.class)
class RemehaCollectionSettingsIT {
	@TempDir
	Path legacy;

	@Test
	void testV17ToV18PreservesDataAndConsentAndRemainsCompatibleWithPreviousMigrations(DatabaseFixture database) throws Exception {
		assertTrue(database.isDisposable());
		var jdbc = new JdbcTemplate(database.dataSource());
		Flyway.configure().dataSource(database.dataSource()).target("17").load().migrate();
		jdbc.update("UPDATE remeha_authentication SET enabled=TRUE,sealed_secret='synthetic-ciphertext',revision=7 WHERE id=1");
		jdbc.update("""
				INSERT INTO remeha_energy_poll
				(source_id,appliance_id,granularity,collected_second,collected_nano,next_attempt_ms,outcome,period_count,payload_bytes,payload)
				VALUES ('fixture','fixture','MONTHLY',123,0,456,'SUCCESS',1,2,'{}')
				""");
		jdbc.update("""
				INSERT INTO remeha_energy_period
				(source_id,appliance_id,granularity,period_second,period_nano,collected_second,collected_nano,revision,payload_bytes,payload)
				VALUES ('fixture','fixture','MONTHLY',100,0,123,0,1,2,'{}')
				""");
		var auth = jdbc.queryForList("SELECT * FROM remeha_authentication");
		var collection = jdbc.queryForList("SELECT * FROM remeha_collection");
		var period = jdbc.queryForList("SELECT period_second,collected_second,revision,HEX(payload) FROM remeha_energy_period");
		var poll = jdbc.queryForList("SELECT collected_second,next_attempt_ms,outcome,period_count,HEX(payload) FROM remeha_energy_poll");
		assertEquals(1, database.flyway().migrate().migrationsExecuted);
		assertEquals(auth, jdbc.queryForList("SELECT * FROM remeha_authentication"));
		assertEquals(collection, jdbc.queryForList("SELECT * FROM remeha_collection"));
		assertEquals(period, jdbc.queryForList("SELECT period_second,collected_second,revision,HEX(payload) FROM remeha_energy_period"));
		assertEquals(poll, jdbc.queryForList("SELECT collected_second,next_attempt_ms,outcome,period_count,HEX(payload) FROM remeha_energy_poll"));
		assertNull(jdbc.queryForObject("SELECT finalized_until_second FROM remeha_energy_poll", Long.class));
		var settings = new JdbcRemehaCollectionSettingsStore(jdbc, new DataSourceTransactionManager(database.dataSource()));
		assertEquals(RemehaCollectionSettings.defaults(), settings.current());
		try (var files = Files.list(Path.of("src/main/resources/db/migration"))) {
			for (var file : files.filter(p -> !p.getFileName().toString().startsWith("V18__")).toList()) {
				Files.copy(file, legacy.resolve(file.getFileName()));
			}
		}
		var previous = Flyway.configure().dataSource(database.dataSource()).locations("filesystem:" + legacy).load();
		previous.validate();
		assertEquals(0, previous.migrate().migrationsExecuted);
		assertEquals(0, database.flyway().migrate().migrationsExecuted);
	}
}
