package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import java.time.LocalDateTime;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "weather_import_control")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WeatherImportControlEntity {
	@Id
	private Long id;
	@Column(nullable = false, columnDefinition = "longtext")
	private String checkpoint;
	@JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
	@Column(name = "next_attempt_at", columnDefinition = "datetime(6)")
	private LocalDateTime nextAttemptAt;
	@Column(name = "lease_owner", length = 36)
	private String leaseOwner;
	@JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
	@Column(name = "lease_until", columnDefinition = "datetime(6)")
	private LocalDateTime leaseUntil;

	void checkpoint(String value) {
		checkpoint = value;
	}

	void reserve(String owner, LocalDateTime until, LocalDateTime next) {
		leaseOwner = owner;
		leaseUntil = until;
		nextAttemptAt = next;
	}

	void release(LocalDateTime next) {
		leaseOwner = null;
		leaseUntil = null;
		nextAttemptAt = next;
	}
}
