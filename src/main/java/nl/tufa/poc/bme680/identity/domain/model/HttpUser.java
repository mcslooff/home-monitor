package nl.tufa.poc.bme680.identity.domain.model;

import java.util.Set;

public record HttpUser(Long id, String username, PasswordHash passwordHash, boolean enabled, Set<Role> roles,
		long sessionRevision) {

	public HttpUser {
		if (sessionRevision < 0) {
			throw new IllegalArgumentException("Session revision must not be negative");
		}
		roles = Set.copyOf(roles);
	}

	public HttpUser(Long id, String username, PasswordHash passwordHash, boolean enabled, Set<Role> roles) {
		this(id, username, passwordHash, enabled, roles, 0);
	}

	public enum Role {
		USER, ADMIN, SENSOR
	}
}
