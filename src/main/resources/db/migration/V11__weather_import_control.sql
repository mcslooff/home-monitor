-- Restart-safe admission/checkpoint for a single fixed-source importer. No activation on migration.
CREATE TABLE weather_import_control (
    id BIGINT NOT NULL PRIMARY KEY,
    checkpoint LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    next_attempt_at DATETIME(6) NULL,
    lease_owner VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    lease_until DATETIME(6) NULL,
    CONSTRAINT ck_weather_import_checkpoint CHECK(JSON_VALID(checkpoint) AND OCTET_LENGTH(checkpoint) <= 8192),
    CONSTRAINT ck_weather_import_singleton CHECK(id=1)
) ENGINE=InnoDB;
INSERT INTO weather_import_control(id, checkpoint) VALUES(1, '{}');
