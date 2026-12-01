CREATE TABLE measurement (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    device_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_nopad_bin NOT NULL,
    station_name VARCHAR(64) CHARACTER SET ascii COLLATE ascii_nopad_bin NOT NULL,
    measured_at DATETIME(0) NOT NULL COMMENT 'Original device time, UTC seconds',
    received_at DATETIME(3) NOT NULL COMMENT 'Server receipt time, UTC milliseconds',
    temperature DECIMAL(20,6) NOT NULL COMMENT 'Degrees Celsius',
    humidity DECIMAL(20,6) NOT NULL COMMENT 'Relative humidity, percent',
    air_pressure DECIMAL(20,6) NOT NULL COMMENT 'hPa',
    gas_resistance DECIMAL(20,6) NOT NULL COMMENT 'kOhm, not VOC concentration',
    battery_voltage DECIMAL(20,6) NOT NULL COMMENT 'Volts',
    CONSTRAINT uq_measurement_device_time UNIQUE (device_id, measured_at),
    CONSTRAINT ck_measurement_device CHECK (
        CHAR_LENGTH(device_id) BETWEEN 1 AND 64 AND device_id NOT REGEXP '[^A-Za-z0-9_-]'
    ),
    CONSTRAINT ck_measurement_station CHECK (
        CHAR_LENGTH(station_name) BETWEEN 1 AND 64 AND station_name NOT REGEXP '[^A-Za-z0-9_-]'
    ),
    CONSTRAINT ck_measurement_measured_at CHECK (
        measured_at BETWEEN '1970-01-01 00:00:01' AND '9999-12-31 23:59:59'
    ),
    CONSTRAINT ck_measurement_received_at CHECK (
        received_at BETWEEN '1970-01-01 00:00:00.000' AND '9999-12-31 23:59:59.999'
    ),
    CONSTRAINT ck_measurement_temperature CHECK (temperature >= -273.15),
    CONSTRAINT ck_measurement_humidity CHECK (humidity BETWEEN 0 AND 100),
    CONSTRAINT ck_measurement_pressure CHECK (air_pressure > 0),
    CONSTRAINT ck_measurement_gas CHECK (gas_resistance >= 0),
    CONSTRAINT ck_measurement_battery CHECK (battery_voltage BETWEEN 0 AND 5)
) ENGINE=InnoDB;
