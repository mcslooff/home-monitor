package nl.tufa.poc.bme680.identity.application;

import nl.tufa.poc.bme680.identity.domain.model.MqttGrant.Permission;

/** Safe, exact choice for an advisory provisioning/administration preview. */
public record MqttGrantOption(String deviceId, Permission permission, String topic) {
	public String value() {
		return deviceId + ":" + permission.name();
	}
}
