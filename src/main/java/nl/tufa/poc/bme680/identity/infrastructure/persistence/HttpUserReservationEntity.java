package nl.tufa.poc.bme680.identity.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Permanent name only; no credentials or account metadata. */
@Entity
@Table(name = "http_user_reservation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class HttpUserReservationEntity {
	@Id
	@Column(nullable = false, length = 64)
	private String username;
}
