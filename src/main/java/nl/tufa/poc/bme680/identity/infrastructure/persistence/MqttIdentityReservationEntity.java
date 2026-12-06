package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Permanent names only: never retains a password hash or credential secret. */
@Entity
@Table(name = "mqtt_identity_reservation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public class MqttIdentityReservationEntity {
	@Id
	@Column(nullable = false, length = 64)
	private String username;

	@Column(name = "device_id", length = 64)
	private String deviceId;
}
