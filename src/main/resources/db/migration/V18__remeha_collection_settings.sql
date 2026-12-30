CREATE TABLE remeha_collection_settings (
    id BIGINT NOT NULL PRIMARY KEY,
    revision BIGINT NOT NULL DEFAULT 0,
    dashboard_minutes INT NOT NULL DEFAULT 10,
    daily_minutes INT NOT NULL DEFAULT 60,
    monthly_minutes INT NOT NULL DEFAULT 1440,
    yearly_minutes INT NOT NULL DEFAULT 1440,
    processing_delay_minutes INT NOT NULL DEFAULT 60,
    daily_history_days INT NOT NULL DEFAULT 15,
    monthly_history_months INT NOT NULL DEFAULT 18,
    CONSTRAINT ck_remeha_settings_singleton CHECK (id = 1),
    CONSTRAINT ck_remeha_dashboard_minutes CHECK (dashboard_minutes BETWEEN 1 AND 1440),
    CONSTRAINT ck_remeha_daily_minutes CHECK (daily_minutes BETWEEN 60 AND 10080),
    CONSTRAINT ck_remeha_monthly_minutes CHECK (monthly_minutes BETWEEN 60 AND 43200),
    CONSTRAINT ck_remeha_yearly_minutes CHECK (yearly_minutes BETWEEN 60 AND 43200),
    CONSTRAINT ck_remeha_delay_minutes CHECK (processing_delay_minutes BETWEEN 60 AND 2880),
    CONSTRAINT ck_remeha_daily_history CHECK (daily_history_days BETWEEN 1 AND 15),
    CONSTRAINT ck_remeha_monthly_history CHECK (monthly_history_months BETWEEN 1 AND 18)
) ENGINE=InnoDB;

INSERT INTO remeha_collection_settings (id) VALUES (1);

-- Only advanced after a successful final fetch; EMPTY stores no measurements. Old polls are not evidence of finality.
ALTER TABLE remeha_energy_poll ADD COLUMN finalized_until_second BIGINT NULL;
