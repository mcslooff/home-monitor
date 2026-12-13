ALTER TABLE measurement
    ADD COLUMN wet_bulb_temperature DECIMAL(20,6) NULL,
    ADD COLUMN dew_point_temperature DECIMAL(20,6) NULL,
    ADD COLUMN moist_air_enthalpy DECIMAL(20,6) NULL,
    ADD COLUMN absolute_humidity DECIMAL(20,6) NULL,
    ADD COLUMN vapor_pressure_deficit DECIMAL(20,6) NULL,
    ADD COLUMN humidex DECIMAL(20,6) NULL,
    ADD COLUMN wbgt_shade DECIMAL(20,6) NULL,
    ADD COLUMN degree_of_saturation DECIMAL(20,6) NULL,
    ADD COLUMN compensated_gas_resistance DECIMAL(24,6) NULL,
    ADD COLUMN calculation_version INT NULL;

-- Versioned, committed checkpoint for the Java backfill, separate from Flyway's schema transaction.
CREATE TABLE measurement_calculation_backfill (
    version INT NOT NULL PRIMARY KEY,
    last_id BIGINT NOT NULL DEFAULT 0,
    processed_rows BIGINT NOT NULL DEFAULT 0,
    completed BOOLEAN NOT NULL DEFAULT FALSE
);
INSERT INTO measurement_calculation_backfill(version) VALUES (1);
