package nl.tufa.poc.bme680.routes;

import java.util.Arrays;
import java.util.List;

import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.controller.dto.StationDto;
import nl.tufa.poc.bme680.identity.application.MqttAuthorizationService;
import nl.tufa.poc.bme680.identity.domain.model.MqttClientId;

/** MQTT-specific boundary; HTTP DTO handling remains unchanged. */
public final class MqttMeasurementSource {
	private MqttMeasurementSource() {
	}

	public static List<String> topics(String configured) {
		if (configured == null) {
			throw new IllegalArgumentException("Configure at least one concrete MQTT measurement topic");
		}
		var topics = Arrays.stream(configured.split(",", -1)).map(String::trim).toList();
		if (topics.isEmpty() || topics.size() > 64 || topics.stream().anyMatch(topic ->
				!MqttAuthorizationService.isMeasurementTopic(topic))
				|| topics.stream().distinct().count() != topics.size()) {
			throw new IllegalArgumentException("Configure 1–64 distinct, concrete MQTT measurement topics");
		}
		return topics;
	}

	public static void requireCredentials(boolean enabled, String username, String password, String clientId) {
		if (!enabled) {
			return;
		}
		var parsed = MqttClientId.parse(clientId);
		if (username == null || username.isBlank() || password == null || password.isBlank()
				|| parsed.isEmpty() || !parsed.get().username().equals(username) || parsed.get().connection() != null) {
			throw new IllegalArgumentException(
					"Enabled MQTT routes require SERVICE credentials and a matching current base client ID");
		}
	}

	public static Bme680MeasurementDto bind(String configuredTopic, String receivedTopic, Bme680MeasurementDto dto) {
		if (!MqttAuthorizationService.isMeasurementTopic(receivedTopic) || !receivedTopic.equals(configuredTopic)) {
			throw new IllegalArgumentException("MQTT source does not match the configured measurement topic");
		}
		if (dto == null || dto.getStation() == null) {
			throw new IllegalArgumentException("MQTT measurement must include station data");
		}
		String deviceId = receivedTopic.substring("sensors/".length(), receivedTopic.length() - "/measur".length());
		var station = dto.getStation();
		return new Bme680MeasurementDto(dto.getTimestamp(),
				new StationDto(deviceId, deviceId, station.getVersion(), station.getPower()), dto.getMeasurement());
	}
}
