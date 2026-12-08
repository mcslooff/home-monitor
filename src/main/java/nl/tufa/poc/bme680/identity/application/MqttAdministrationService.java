package nl.tufa.poc.bme680.identity.application;

import static nl.tufa.poc.bme680.identity.application.MqttManagementException.Reason.CONFLICT;
import static nl.tufa.poc.bme680.identity.application.MqttManagementException.Reason.INVALID_REQUEST;
import static nl.tufa.poc.bme680.identity.application.MqttManagementException.Reason.NOT_FOUND;

import java.util.List;
import java.util.ArrayList;
import java.util.Optional;
import java.util.regex.Pattern;

import nl.tufa.poc.bme680.identity.application.port.MqttAdministrationTransaction;
import nl.tufa.poc.bme680.identity.application.port.MqttSecretGenerator;
import nl.tufa.poc.bme680.identity.application.port.MqttSessionBarrier;
import nl.tufa.poc.bme680.identity.application.port.PasswordHasher;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant.Permission;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity.Kind;
import nl.tufa.poc.bme680.identity.domain.port.MqttIdentityRepository;

public class MqttAdministrationService {
	private static final Pattern PRODUCER_TOPIC = Pattern.compile("sensors/([A-Za-z0-9_-]{1,64})/measur");
	private final MqttIdentityRepository identities;
	private final PasswordHasher passwords;
	private final MqttSecretGenerator secrets;
	private final MqttAdministrationTransaction transaction;
	private final Optional<String> producerTopic;
	private final MqttSessionBarrier sessions;

	public MqttAdministrationService(MqttIdentityRepository identities, PasswordHasher passwords,
			MqttSecretGenerator secrets, MqttAdministrationTransaction transaction, Optional<String> producerTopic,
			MqttSessionBarrier sessions) {
		this.identities = identities;
		this.passwords = passwords;
		this.secrets = secrets;
		this.transaction = transaction;
		this.producerTopic = producerTopic;
		this.sessions = sessions;
	}

	public IssuedMqttCredential createDevice(String username, String deviceId) {
		validateUsername(username);
		validateDeviceId(deviceId);
		return transaction.execute(() -> {
			requireUniqueUsername(username);
			if (identities.findByDeviceId(deviceId).isPresent() || identities.isDeviceIdReserved(deviceId)
					|| identities.hasDeviceHistory(deviceId)) {
				throw new MqttManagementException(CONFLICT, "Device ID is already in use, reserved or has measurement history");
			}
			String secret = newSecret();
			var device = identities.save(new MqttIdentity(null, username, passwords.hash(secret), true, Kind.DEVICE, deviceId));
			String topic = measurementTopic(deviceId);
			identities.addGrant(new MqttGrant(device.id(), topic, Permission.PUBLISH));
			// Account creation order must not change the service's exact subscriptions.
			for (var service : identities.findAll()) {
				if (service.kind() == Kind.SERVICE) {
					identities.addGrant(new MqttGrant(service.id(), topic, Permission.SUBSCRIBE));
				}
			}
			return new IssuedMqttCredential(summary(device), secret);
		});
	}

	public IssuedMqttCredential createService(String username) {
		validateUsername(username);
		return transaction.execute(() -> {
			requireUniqueUsername(username);
			producerTopic.ifPresent(topic -> {
				var match = PRODUCER_TOPIC.matcher(topic);
				if (!match.matches() || identities.findByDeviceId(match.group(1)).isEmpty()) {
					throw new MqttManagementException(CONFLICT,
							"Producer topic must identify a provisioned device measurement topic");
				}
			});
			String secret = newSecret();
			var service = identities.save(new MqttIdentity(null, username, passwords.hash(secret), true, Kind.SERVICE, null));
			for (var device : identities.findAll()) {
				if (device.kind() == Kind.DEVICE) {
					identities.addGrant(new MqttGrant(service.id(), measurementTopic(device.deviceId()), Permission.SUBSCRIBE));
				}
			}
			producerTopic.ifPresent(topic -> identities.addGrant(new MqttGrant(service.id(), topic, Permission.PUBLISH)));
			return new IssuedMqttCredential(summary(service), secret);
		});
	}

	public List<MqttIdentitySummary> list() {
		return identities.findAll().stream().map(this::summary).toList();
	}

	public MqttIdentitySummary get(long id) {
		return summary(requireIdentity(id));
	}

	/** Advisory choices only; mutations always recheck the current transaction state. */
	public List<MqttGrantOption> grantOptions(long id) {
		var identity = requireIdentity(id);
		var options = new ArrayList<MqttGrantOption>();
		for (var device : identities.findAll()) {
			if (device.kind() != Kind.DEVICE) {
				continue;
			}
			for (var permission : Permission.values()) {
				try {
					var grant = requireAllowedGrant(identity, device.deviceId(), permission, true);
					options.add(new MqttGrantOption(device.deviceId(), permission, grant.topic()));
				} catch (MqttManagementException exception) {
					if (exception.reason() != INVALID_REQUEST) {
						throw exception;
					}
				}
			}
		}
		return List.copyOf(options);
	}

	public MqttGrantOption previewDeviceGrant(String deviceId) {
		validateDeviceId(deviceId);
		return new MqttGrantOption(deviceId, Permission.PUBLISH, measurementTopic(deviceId));
	}

	public List<MqttGrantOption> previewServiceGrants() {
		var grants = new ArrayList<MqttGrantOption>();
		for (var device : identities.findAll()) {
			if (device.kind() == Kind.DEVICE) {
				grants.add(new MqttGrantOption(device.deviceId(), Permission.SUBSCRIBE, measurementTopic(device.deviceId())));
			}
		}
		producerTopic.ifPresent(topic -> {
			var match = PRODUCER_TOPIC.matcher(topic);
			if (!match.matches() || identities.findByDeviceId(match.group(1)).isEmpty()) {
				throw new MqttManagementException(CONFLICT, "Producer topic must identify a provisioned device measurement topic");
			}
			grants.add(new MqttGrantOption(match.group(1), Permission.PUBLISH, topic));
		});
		return List.copyOf(grants);
	}

	public IssuedMqttCredential rotate(long id) {
		requireIdentity(id);
		return sessions.withDisconnectedSessions(() -> transaction.execute(() -> {
			var identity = requireIdentity(id);
			String secret = newSecret();
			var updated = identities.save(new MqttIdentity(identity.id(), identity.username(), passwords.hash(secret),
					identity.enabled(), identity.kind(), identity.deviceId(), Math.incrementExact(identity.credentialGeneration())));
			return new IssuedMqttCredential(summary(updated), secret);
		}));
	}

	public MqttIdentitySummary setEnabled(long id, boolean enabled) {
		requireIdentity(id);
		java.util.function.Supplier<MqttIdentitySummary> change = () -> transaction.execute(() -> {
			var identity = requireIdentity(id);
			var updated = identities.save(new MqttIdentity(identity.id(), identity.username(), identity.passwordHash(),
					enabled, identity.kind(), identity.deviceId(),
					enabled ? identity.credentialGeneration() : Math.incrementExact(identity.credentialGeneration())));
			return summary(updated);
		});
		return enabled ? change.get() : sessions.withDisconnectedSessions(change);
	}

	public MqttIdentitySummary grant(long id, String deviceId, Permission permission) {
		validateGrantRequest(deviceId, permission);
		return transaction.execute(() -> {
			var identity = requireIdentity(id);
			var grant = requireAllowedGrant(identity, deviceId, permission, true);
			if (!identities.findGrants(id).contains(grant)) {
				identities.addGrant(grant);
			}
			return summary(identity);
		});
	}

	public MqttIdentitySummary revoke(long id, String deviceId, Permission permission) {
		validateGrantRequest(deviceId, permission);
		// Reject invalid requests without stopping the broker; recheck after acquiring
		// the transaction lock inside the barrier to handle concurrent administration.
		requireAllowedGrant(requireIdentity(id), deviceId, permission, false);
		return sessions.withDisconnectedSessions(() -> transaction.execute(() -> {
			var identity = requireIdentity(id);
			var grant = requireAllowedGrant(identity, deviceId, permission, false);
			if (identities.findGrants(id).contains(grant)) {
				identities.removeGrant(grant);
				identity = fence(identity);
			}
			return summary(identity);
		}));
	}

	public MqttDeletionResult delete(long id) {
		requireIdentity(id);
		return sessions.withDisconnectedSessions(() -> transaction.execute(() -> {
			var identity = requireIdentity(id);
			var affected = new ArrayList<MqttIdentitySummary>();
			if (identity.kind() == Kind.DEVICE) {
				String topic = measurementTopic(identity.deviceId());
				for (var service : identities.findAll()) {
					if (service.kind() != Kind.SERVICE) {
						continue;
					}
					var removed = identities.findGrants(service.id()).stream()
							.filter(grant -> grant.topic().equals(topic)).toList();
					if (!removed.isEmpty()) {
						removed.forEach(identities::removeGrant);
						affected.add(summary(fence(service)));
					}
				}
			}
			identities.reserveDeletedIdentity(identity.username(), identity.deviceId());
			identities.deleteIdentity(id);
			return new MqttDeletionResult(id, affected);
		}));
	}

	private MqttIdentity fence(MqttIdentity identity) {
		return identities.save(new MqttIdentity(identity.id(), identity.username(), identity.passwordHash(),
				identity.enabled(), identity.kind(), identity.deviceId(), Math.incrementExact(identity.credentialGeneration())));
	}

	private MqttGrant requireAllowedGrant(MqttIdentity identity, String deviceId, Permission permission, boolean adding) {
		var grant = new MqttGrant(identity.id(), measurementTopic(deviceId), permission);
		if (identity.kind() == Kind.DEVICE
				&& (permission != Permission.PUBLISH || !deviceId.equals(identity.deviceId()))) {
			throw new MqttManagementException(INVALID_REQUEST, "DEVICE grants are limited to publishing its own measurement topic");
		}
		if (identities.findByDeviceId(deviceId).isEmpty()) {
			throw new MqttManagementException(NOT_FOUND, "Grant target device is not provisioned");
		}
		if (identity.kind() == Kind.SERVICE && permission == Permission.PUBLISH
				&& !producerTopic.filter(grant.topic()::equals).isPresent()
				&& (adding || !identities.findGrants(identity.id()).contains(grant))) {
			throw new MqttManagementException(INVALID_REQUEST, "SERVICE publish grants require the configured producer topic");
		}
		// An existing producer grant may still be revoked after producer opt-out;
		// this removes permission, never restores or broadens it.
		return grant;
	}

	private static void validateGrantRequest(String deviceId, Permission permission) {
		validateDeviceId(deviceId);
		if (permission == null) {
			throw new MqttManagementException(INVALID_REQUEST, "Permission is required");
		}
	}

	private static void validateDeviceId(String deviceId) {
		if (deviceId == null || !deviceId.matches("[A-Za-z0-9_-]{1,64}")) {
			throw new MqttManagementException(INVALID_REQUEST, "Invalid device ID");
		}
	}

	private MqttIdentity requireIdentity(long id) {
		return identities.findById(id).orElseThrow(() -> new MqttManagementException(NOT_FOUND, "MQTT identity not found"));
	}

	private MqttIdentitySummary summary(MqttIdentity identity) {
		return MqttIdentitySummary.from(identity, identities.findGrants(identity.id()));
	}

	private void requireUniqueUsername(String username) {
		if (identities.findByUsername(username).isPresent() || identities.isUsernameReserved(username)) {
			throw new MqttManagementException(CONFLICT, "MQTT username already exists or is reserved");
		}
	}

	private String newSecret() {
		String secret = secrets.generate();
		if (secret == null || !secret.matches("[A-Za-z0-9_-]{43}")) {
			throw new IllegalStateException("MQTT secret generator returned an invalid credential");
		}
		return secret;
	}

	private static String measurementTopic(String deviceId) {
		return "sensors/" + deviceId + "/measur";
	}

	private static void validateUsername(String username) {
		if (username == null || !username.matches("[A-Za-z0-9_.@-]{1,64}")) {
			throw new MqttManagementException(INVALID_REQUEST, "Invalid MQTT username");
		}
	}
}
