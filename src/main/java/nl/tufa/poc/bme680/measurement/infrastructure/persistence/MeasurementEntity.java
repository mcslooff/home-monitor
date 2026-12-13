package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Embedded;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "measurement")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
@Builder
public class MeasurementEntity {
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "device_id", nullable = false, length = 64)
	private String deviceId;

	@Column(name = "station_name", nullable = false, length = 64)
	private String stationName;

	// JDBC 4.2 LocalDateTime binding avoids implicit JVM/session timezone conversion.
	@JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
	@Column(name = "measured_at", nullable = false, columnDefinition = "datetime(0)")
	private LocalDateTime measuredAt;

	@JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
	@Column(name = "received_at", nullable = false, columnDefinition = "datetime(3)")
	private LocalDateTime receivedAt;

	@Column(nullable = false, precision = 20, scale = 6)
	private BigDecimal temperature;

	@Column(nullable = false, precision = 20, scale = 6)
	private BigDecimal humidity;

	@Column(name = "air_pressure", nullable = false, precision = 20, scale = 6)
	private BigDecimal airPressure;

	@Column(name = "gas_resistance", nullable = false, precision = 20, scale = 6)
	private BigDecimal gasResistance;

	@Column(name = "battery_voltage", nullable = false, precision = 20, scale = 6)
	private BigDecimal batteryVoltage;

	@Embedded
	private StoredAirProperties calculated;
}
