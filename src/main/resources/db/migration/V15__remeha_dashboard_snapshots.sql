-- Whole successful collections, independent of BME680, weather and authentication tables.
-- Epoch seconds + nanoseconds preserve collection instants without DATETIME(6) truncation.
CREATE TABLE remeha_dashboard_snapshot (
    source_id VARBINARY(128) NOT NULL,
    collected_second BIGINT NOT NULL,
    collected_nano INT NOT NULL,
    encoding_version INT NOT NULL,
    payload_bytes INT NOT NULL,
    payload MEDIUMBLOB NOT NULL,
    PRIMARY KEY (source_id, collected_second, collected_nano),
    CONSTRAINT chk_remeha_snapshot_nano CHECK (collected_nano BETWEEN 0 AND 999999999),
    CONSTRAINT chk_remeha_snapshot_version CHECK (encoding_version = 1),
    CONSTRAINT chk_remeha_snapshot_bytes CHECK
        (payload_bytes BETWEEN 2 AND 4194304 AND payload_bytes = OCTET_LENGTH(payload))
) ENGINE=InnoDB;
