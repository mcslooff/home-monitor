CREATE TABLE remeha_energy_period (
    source_id VARBINARY(128) NOT NULL,
    appliance_id VARBINARY(512) NOT NULL,
    granularity VARCHAR(7) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    period_second BIGINT NOT NULL,
    period_nano INT NOT NULL,
    collected_second BIGINT NOT NULL,
    collected_nano INT NOT NULL,
    revision BIGINT NOT NULL,
    encoding_version INT NOT NULL DEFAULT 1,
    payload_bytes INT NOT NULL,
    payload BLOB NOT NULL,
    PRIMARY KEY (source_id,appliance_id,granularity,period_second,period_nano),
    CONSTRAINT ck_remeha_energy_granularity CHECK (granularity IN ('DAILY','MONTHLY','YEARLY')),
    CONSTRAINT ck_remeha_energy_nanos CHECK (period_nano BETWEEN 0 AND 999999999 AND collected_nano BETWEEN 0 AND 999999999),
    CONSTRAINT ck_remeha_energy_revision CHECK (revision > 0),
    CONSTRAINT ck_remeha_energy_payload CHECK (encoding_version=1 AND payload_bytes=OCTET_LENGTH(payload) AND payload_bytes BETWEEN 2 AND 32768)
) ENGINE=InnoDB;

CREATE TABLE remeha_energy_poll (
    source_id VARBINARY(128) NOT NULL,
    appliance_id VARBINARY(512) NOT NULL,
    granularity VARCHAR(7) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    collected_second BIGINT NOT NULL,
    collected_nano INT NOT NULL,
    next_attempt_ms BIGINT NOT NULL,
    outcome VARCHAR(24) NOT NULL,
    period_count INT NULL,
    encoding_version INT NOT NULL DEFAULT 1,
    payload_bytes INT NOT NULL,
    payload BLOB NOT NULL,
    PRIMARY KEY (source_id,appliance_id,granularity),
    CONSTRAINT ck_remeha_energy_poll_granularity CHECK (granularity IN ('DAILY','MONTHLY','YEARLY')),
    CONSTRAINT ck_remeha_energy_poll_nanos CHECK (collected_nano BETWEEN 0 AND 999999999),
    CONSTRAINT ck_remeha_energy_poll_count CHECK (period_count IS NULL OR period_count BETWEEN 0 AND 64),
    CONSTRAINT ck_remeha_energy_poll_payload CHECK (encoding_version=1 AND payload_bytes=OCTET_LENGTH(payload) AND payload_bytes BETWEEN 2 AND 32768)
) ENGINE=InnoDB;
