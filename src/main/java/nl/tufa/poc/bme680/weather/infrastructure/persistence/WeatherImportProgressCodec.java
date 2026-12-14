package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import java.time.Instant;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import nl.tufa.poc.bme680.weather.domain.model.WeatherImportProgress;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportWindow.Kind;

final class WeatherImportProgressCodec {
	private final JsonMapper mapper = JsonMapper.builder().build();

	String encode(WeatherImportProgress progress) {
		var root = mapper.createObjectNode();
		root.put("version", 1);
		root.put("activatedAt", text(progress.activatedAt()));
		root.put("nextLiveAt", text(progress.nextLiveAt()));
		root.put("repairCursor", text(progress.repairCursor()));
		root.put("nextRepairPassAt", text(progress.nextRepairPassAt()));
		root.put("lastGoodMeasuredAt", text(progress.lastGoodMeasuredAt()));
		root.put("lastSuccessfulImportAt", text(progress.lastSuccessfulImportAt()));
		root.put("lastFailure", progress.lastFailure());
		root.put("lastFailureAt", text(progress.lastFailureAt()));
		root.put("blockedUntil", text(progress.blockedUntil()));
		root.put("consecutiveFailures", progress.consecutiveFailures());
		root.put("authenticationBlocked", progress.authenticationBlocked());
		if (progress.pending() != null) {
			var pending = root.putObject("pending");
			pending.put("kind", progress.pending().kind().name());
			pending.put("from", text(progress.pending().from()));
			pending.put("to", text(progress.pending().to()));
			pending.put("completesRepairPass", progress.pending().completesRepairPass());
		}
		return mapper.writeValueAsString(root);
	}

	WeatherImportProgress decode(String json) {
		var root = mapper.readTree(json);
		if (!root.isObject() || !root.isEmpty() && (root.path("version").asInt() != 1
				|| time(root, "activatedAt") == null || time(root, "nextLiveAt") == null
				|| time(root, "repairCursor") == null || time(root, "nextRepairPassAt") == null
				|| !root.path("authenticationBlocked").isBoolean())) {
			throw new IllegalStateException("Invalid import checkpoint");
		}
		var pending = root.path("pending");
		return WeatherImportProgress.builder()
				.activatedAt(time(root, "activatedAt")).nextLiveAt(time(root, "nextLiveAt"))
				.repairCursor(time(root, "repairCursor")).nextRepairPassAt(time(root, "nextRepairPassAt"))
				.lastGoodMeasuredAt(time(root, "lastGoodMeasuredAt"))
				.lastSuccessfulImportAt(time(root, "lastSuccessfulImportAt"))
				.lastFailure(root.path("lastFailure").isTextual() ? root.path("lastFailure").asText() : null)
				.lastFailureAt(time(root, "lastFailureAt"))
				.blockedUntil(time(root, "blockedUntil"))
				.consecutiveFailures(root.path("consecutiveFailures").asInt(0))
				.authenticationBlocked(root.path("authenticationBlocked").asBoolean(false))
				.pending(pending.isObject() ? new WeatherImportWindow(Kind.valueOf(pending.path("kind").asText()),
						time(pending, "from"), time(pending, "to"), pending.path("completesRepairPass").asBoolean(false)) : null)
				.build();
	}

	private Instant time(JsonNode root, String field) {
		return root.path(field).isTextual() ? Instant.parse(root.path(field).asText()) : null;
	}

	private String text(Instant value) {
		return value == null ? null : value.toString();
	}
}
