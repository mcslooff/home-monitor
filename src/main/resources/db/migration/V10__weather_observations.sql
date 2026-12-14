-- Separate external observations: no mutation or foreign key to BME680/accounts.
CREATE TABLE weather_observation (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    provider VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    collection_name VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    station_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    station_name VARCHAR(64) NOT NULL,
    latitude DECIMAL(9,6) NOT NULL,
    longitude DECIMAL(9,6) NOT NULL,
    contract_version INT NOT NULL,
    measured_at DATETIME(0) NOT NULL,
    received_at DATETIME(6) NOT NULL,
    last_supplemented_at DATETIME(6) NULL,
    -- Decimal tokens are strings in a bounded JSON snapshot, avoiding silent DECIMAL rounding.
    -- Each field includes status, unit, interval, method and its own reception timestamp.
    readings LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    CONSTRAINT uq_weather_source_time UNIQUE(provider, collection_name, station_id, measured_at),
    CONSTRAINT ck_weather_readings CHECK(JSON_VALID(readings) AND OCTET_LENGTH(readings) <= 65535)
) ENGINE=InnoDB;

CREATE TABLE weather_conflict (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    observation_id BIGINT NOT NULL,
    parameter_name VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    original_value VARCHAR(1100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    original_status VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    candidate_value VARCHAR(1100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    candidate_status VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    candidate_received_at DATETIME(6) NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    CONSTRAINT fk_weather_conflict_observation FOREIGN KEY(observation_id)
        REFERENCES weather_observation(id),
    CONSTRAINT uq_weather_conflict UNIQUE(observation_id, parameter_name, fingerprint)
) ENGINE=InnoDB;
