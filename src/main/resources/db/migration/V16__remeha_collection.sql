CREATE TABLE remeha_collection (
    id BIGINT NOT NULL PRIMARY KEY,
    source_id VARCHAR(43) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    outcome VARCHAR(24) NOT NULL DEFAULT 'WAITING',
    attempted_at_ms BIGINT NULL,
    succeeded_at_ms BIGINT NULL,
    next_attempt_ms BIGINT NOT NULL DEFAULT 0,
    failures INT NOT NULL DEFAULT 0,
    lease_owner VARCHAR(36) NULL,
    lease_until_ms BIGINT NOT NULL DEFAULT 0,
    completed_owner VARCHAR(36) NULL,
    CONSTRAINT ck_remeha_collection_singleton CHECK (id = 1),
    CONSTRAINT ck_remeha_collection_failures CHECK (failures BETWEEN 0 AND 7)
) ENGINE=InnoDB;

INSERT INTO remeha_collection (id,source_id) VALUES (1,CONCAT('remeha-',UUID()));
