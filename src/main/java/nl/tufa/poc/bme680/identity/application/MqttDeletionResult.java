package nl.tufa.poc.bme680.identity.application;

import java.util.List;

/** Metadata needed to update external SERVICE client IDs after device removal. */
public record MqttDeletionResult(long deletedId, List<MqttIdentitySummary> affectedIdentities) {
	public MqttDeletionResult {
		affectedIdentities = List.copyOf(affectedIdentities);
	}
}
