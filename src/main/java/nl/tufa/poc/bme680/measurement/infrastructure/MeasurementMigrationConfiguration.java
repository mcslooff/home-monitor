package nl.tufa.poc.bme680.measurement.infrastructure;

import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import nl.tufa.poc.bme680.measurement.infrastructure.persistence.AirPropertiesBackfill;

@Configuration(proxyBeanMethods = false)
public class MeasurementMigrationConfiguration {
	@Bean
	FlywayMigrationStrategy measurementMigrations() {
		return flyway -> {
			flyway.migrate();
			if (flyway.info().current().getVersion().isAtLeast("9")) {
				try {
					new AirPropertiesBackfill(flyway.getConfiguration().getDataSource()).run();
				} catch (java.sql.SQLException failure) {
					throw new IllegalStateException("Measurement backfill failed; startup stopped, restart to resume", failure);
				}
			}
		};
	}
}
