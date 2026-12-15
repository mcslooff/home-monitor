package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "weather_observation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WeatherObservationEntity {
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	@Column(nullable = false, length = 16, updatable = false)
	private String provider;
	@Column(name = "collection_name", nullable = false, length = 128, updatable = false)
	private String collection;
	@Column(name = "station_id", nullable = false, length = 64, updatable = false)
	private String stationId;
	@Column(name = "station_name", nullable = false, length = 64, updatable = false)
	private String stationName;
	@Column(nullable = false, precision = 9, scale = 6, updatable = false)
	private BigDecimal latitude;
	@Column(nullable = false, precision = 9, scale = 6, updatable = false)
	private BigDecimal longitude;
	@Column(name = "contract_version", nullable = false, updatable = false)
	private int contractVersion;
	@JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
	@Column(name = "measured_at", nullable = false, columnDefinition = "datetime(0)", updatable = false)
	private LocalDateTime measuredAt;
	@JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
	@Column(name = "received_at", nullable = false, columnDefinition = "datetime(6)", updatable = false)
	private LocalDateTime receivedAt;
	@JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
	@Column(name = "last_supplemented_at", columnDefinition = "datetime(6)")
	private LocalDateTime lastSupplementedAt;
	@Column(nullable = false, columnDefinition = "longtext")
	private String readings;

	void supplement(String snapshot, LocalDateTime at) {
		readings = snapshot;
		if (lastSupplementedAt == null || at.isAfter(lastSupplementedAt)) {
			lastSupplementedAt = at.isBefore(receivedAt) ? receivedAt : at;
		}
	}

	void initialize(String snapshot) {
		readings = snapshot;
	}
}
