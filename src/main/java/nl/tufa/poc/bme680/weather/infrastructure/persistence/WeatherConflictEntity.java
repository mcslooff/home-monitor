package nl.tufa.poc.bme680.weather.infrastructure.persistence;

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
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "weather_conflict")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public class WeatherConflictEntity {
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	@Column(name = "observation_id", nullable = false)
	private Long observationId;
	@Column(name = "parameter_name", nullable = false, length = 16)
	private String parameterName;
	@Column(name = "original_value", nullable = false, length = 1100)
	private String originalValue;
	@Column(name = "original_status", nullable = false, length = 24)
	private String originalStatus;
	@Column(name = "candidate_value", nullable = false, length = 1100)
	private String candidateValue;
	@Column(name = "candidate_status", nullable = false, length = 24)
	private String candidateStatus;
	@JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
	@Column(name = "candidate_received_at", nullable = false, columnDefinition = "datetime(6)")
	private LocalDateTime candidateReceivedAt;
	@Column(nullable = false, length = 64)
	private String fingerprint;
}
