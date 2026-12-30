package nl.tufa.poc.bme680.measurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.TimeZone;

import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;

import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementMigrationConfiguration;
import nl.tufa.poc.bme680.measurement.infrastructure.MeasurementTimeConfiguration;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.AirPropertiesBackfill;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.JpaMeasurementRepositoryAdapter;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementEntity;
import nl.tufa.poc.bme680.measurement.infrastructure.persistence.SpringDataMeasurementRepository;

@Timeout(120)
@ExtendWith(DatabaseFixtureExtension.class)
class AirPropertiesBackfillIT {
	@Test
	void testV8UpgradeBoundedRollbackResumeStartupAndStoredPrecisionWithoutRawChanges(
			@DatabaseFixtureExtension.Migration DatabaseFixture database) throws Exception {
		try (database) {
			Flyway.configure().dataSource(database.dataSource()).target("8").load().migrate();
			var jdbc = new JdbcTemplate(database.dataSource());
			for (int index = 1; index <= 1001; index++) {
				var raw = raw(index);
				jdbc.update("""
						INSERT INTO measurement(device_id,station_name,measured_at,received_at,
							temperature,humidity,air_pressure,gas_resistance,battery_voltage)
						VALUES (?,?, '2026-12-01 10:00:00', '2026-12-01 10:00:01.123', ?,?,?,?,?)
						""", raw.deviceId(), raw.stationName(), raw.temperature(), raw.humidity(),
						raw.airPressure(), raw.gasResistance(), raw.batteryVoltage());
			}
			var before = rawSnapshot(jdbc);
			assertEquals(10, database.flyway().migrate().migrationsExecuted);
			assertEquals(1001, jdbc.queryForObject("SELECT COUNT(*) FROM measurement WHERE calculation_version IS NULL", Integer.class));
			assertTrue(new AirPropertiesBackfill(database.dataSource()).runBatch());
			assertEquals(250, jdbc.queryForObject("SELECT processed_rows FROM measurement_calculation_backfill", Integer.class));
			// A normal schema constraint makes batch 2 fail: all its results and checkpoint must roll back.
			jdbc.execute("ALTER TABLE measurement ADD CONSTRAINT chk_backfill_fixture CHECK (device_id <> 'legacy300' OR calculation_version IS NULL)");
			assertThrows(SQLException.class, () -> new AirPropertiesBackfill(database.dataSource()).runBatch());
			assertEquals(250, jdbc.queryForObject("SELECT last_id FROM measurement_calculation_backfill", Integer.class));
			assertEquals(250, jdbc.queryForObject("SELECT COUNT(*) FROM measurement WHERE calculation_version=1", Integer.class));
			jdbc.execute("ALTER TABLE measurement DROP CONSTRAINT chk_backfill_fixture");
			var previousZone = TimeZone.getDefault();
			try {
				TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"));
				// The production Flyway strategy resumes before JPA validation / writer creation.
				try (var context = new SpringApplicationBuilder(Configuration.class).web(WebApplicationType.NONE)
						.initializers(app -> TestPropertyValues.of(database.springProperties()).applyTo(app)).run()) {
					assertTrue(jdbc.queryForObject("SELECT completed FROM measurement_calculation_backfill", Boolean.class));
					assertEquals(before, rawSnapshot(jdbc));
					assertEquals(1001, jdbc.queryForObject("SELECT processed_rows FROM measurement_calculation_backfill", Integer.class));
					var repository = context.getBean(MeasurementRepository.class);
					for (int index : List.of(1, 2, 3, 4, 501, 1001)) {
						var raw = raw(index);
						var actual = repository.find(raw.deviceId(), raw.measuredAt()).orElseThrow();
						assertEquals(MeasurementSamples.persisted(raw), actual);
						var newRow = raw.toBuilder().deviceId(raw.deviceId() + "new").build();
						assertEquals(MeasurementRepository.StoreResult.STORED, repository.store(newRow));
						assertEquals(actual.calculated(), repository.find(newRow.deviceId(), newRow.measuredAt()).orElseThrow().calculated());
					}
					var unsupported = repository.find("legacy2", raw(2).measuredAt()).orElseThrow().calculated();
					assertEquals(1, unsupported.version());
					assertNull(unsupported.absoluteHumidity());
					assertNull(unsupported.compensatedGasResistance());
					var maximum = repository.find("legacy3", raw(3).measuredAt()).orElseThrow().calculated();
					assertTrue(maximum.compensatedGasResistance().precision() > 20);
					assertNotNull(maximum.wetBulb());
					assertNull(repository.find("legacy4", raw(4).measuredAt()).orElseThrow().calculated().dewPoint());
					// Derived content/version is not part of raw duplicate equality, nor trusted on insert.
					var forged = raw(1).toBuilder().deviceId("newversion")
							.calculated(AirProperties.builder().version(99).enthalpy(BigDecimal.TEN).build()).build();
					assertEquals(MeasurementRepository.StoreResult.STORED, repository.store(forged));
					assertEquals(AirProperties.from(forged).stored(), repository.find("newversion", forged.measuredAt()).orElseThrow().calculated());
					jdbc.update("UPDATE measurement SET calculation_version=99, moist_air_enthalpy=42 WHERE device_id='newversion'");
					assertEquals(MeasurementRepository.StoreResult.DUPLICATE, repository.store(forged));
					assertEquals(new BigDecimal("42.000000"), repository.find("newversion", forged.measuredAt()).orElseThrow().calculated().enthalpy());
				}
			} finally {
				TimeZone.setDefault(previousZone);
			}
			var finished = jdbc.queryForList("SELECT * FROM measurement ORDER BY id");
			assertFalse(new AirPropertiesBackfill(database.dataSource()).runBatch());
			new AirPropertiesBackfill(database.dataSource()).run();
			assertEquals(finished, jdbc.queryForList("SELECT * FROM measurement ORDER BY id"));
			assertEquals(0, database.flyway().migrate().migrationsExecuted);
		}
	}

	private List<java.util.Map<String, Object>> rawSnapshot(JdbcTemplate jdbc) {
		return jdbc.queryForList("""
				SELECT id,device_id,station_name,DATE_FORMAT(measured_at,'%Y-%m-%d %H:%i:%s') AS measured,
					DATE_FORMAT(received_at,'%Y-%m-%d %H:%i:%s.%f') AS received,temperature,humidity,
					air_pressure,gas_resistance,battery_voltage FROM measurement ORDER BY id
				""");
	}

	private Measurement raw(int index) {
		return new Measurement("legacy" + index, "Former_station", Instant.parse("2026-12-01T10:00:00Z"),
				Instant.parse("2026-12-01T10:00:01.123Z"), new BigDecimal(index == 2 ? "70" : index == 3 ? "60" : "20"),
				new BigDecimal(index == 4 ? "0" : index == 3 ? "100" : "50"),
				new BigDecimal(index == 3 ? "300" : "1013.25"),
				new BigDecimal(index == 3 ? "99999999999999.999999" : "100"), new BigDecimal("3.8"));
	}

	@TestConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration(exclude = CamelAutoConfiguration.class)
	@EntityScan(basePackageClasses = MeasurementEntity.class)
	@EnableJpaRepositories(basePackageClasses = SpringDataMeasurementRepository.class)
	@Import({MeasurementMigrationConfiguration.class, JpaMeasurementRepositoryAdapter.class, MeasurementTimeConfiguration.class})
	static class Configuration {
	}
}
