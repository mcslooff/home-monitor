CREATE TABLE remeha_authentication (
    id BIGINT NOT NULL PRIMARY KEY,
    revision BIGINT NOT NULL DEFAULT 0,
    sealed_secret MEDIUMTEXT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    authentication_blocked BOOLEAN NOT NULL DEFAULT FALSE,
    next_attempt_ms BIGINT NOT NULL DEFAULT 0,
    validated_at_ms BIGINT NULL,
    lease_owner VARCHAR(36) NULL,
    lease_until_ms BIGINT NOT NULL DEFAULT 0,
    failures INT NOT NULL DEFAULT 0,
    last_failure VARCHAR(24) NULL,
    CONSTRAINT ck_remeha_singleton CHECK (id = 1),
    CONSTRAINT ck_remeha_enabled CHECK (enabled = FALSE OR sealed_secret IS NOT NULL)
) ENGINE=InnoDB;

INSERT INTO remeha_authentication (id) VALUES (1);
