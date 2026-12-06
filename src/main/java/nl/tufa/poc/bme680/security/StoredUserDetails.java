package nl.tufa.poc.bme680.security;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

import lombok.Getter;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser;

/** Stable identity/revision in a session; User erases the password after authentication. */
@Getter
public final class StoredUserDetails extends User {
	private static final long serialVersionUID = 1L;
	private final long accountId;
	private final long sessionRevision;

	public StoredUserDetails(HttpUser user) {
		super(user.username(), user.passwordHash().encoded(), user.enabled(), true, true, true,
				user.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role.name())).toList());
		this.accountId = user.id();
		this.sessionRevision = user.sessionRevision();
	}
}
