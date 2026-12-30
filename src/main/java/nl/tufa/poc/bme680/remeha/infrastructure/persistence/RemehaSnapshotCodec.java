package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTimestamp;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure.Reason;

/** Private version-1 typed JSON envelope. Not provider JSON; never uses Java native serialization. */
final class RemehaSnapshotCodec {
	static final int MAX_BYTES = 4 * 1024 * 1024;
	private final JsonMapper mapper = JsonMapper.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).maxStringLength(4096)
					.maxNameLength(256).maxNumberLength(1100).build())
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
			.enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
			.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
			.addModule(new SimpleModule().addSerializer(BigDecimal.class, new DecimalSerializer())).build();

	byte[] encode(RemehaSnapshot snapshot) {
		try {
			validate(snapshot.dashboard(), 0);
			byte[] bytes = mapper.writeValueAsBytes(snapshot.dashboard());
			if (bytes.length > MAX_BYTES) {
				throw new RemehaSnapshotFailure(Reason.TOO_LARGE);
			}
			return bytes;
		} catch (RemehaSnapshotFailure failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SNAPSHOT_ENCODE, failure);
			throw failure;
		} catch (Exception failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SNAPSHOT_ENCODE, failure);
			throw new RemehaSnapshotFailure(Reason.INVALID);
		}
	}

	RemehaSnapshot decode(String source, Instant collectedAt, int version, byte[] bytes) {
		try {
			if (version != 1 || bytes == null || bytes.length > MAX_BYTES) {
				throw new IllegalArgumentException();
			}
			var dashboard = mapper.readValue(bytes, RemehaDashboard.class);
			validate(dashboard, 0);
			if (!collectedAt.equals(dashboard.collectedAt())) {
				throw new IllegalArgumentException();
			}
			return new RemehaSnapshot(source, dashboard);
		} catch (Exception failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SNAPSHOT_DECODE, failure);
			throw new RemehaSnapshotFailure(Reason.CORRUPT);
		}
	}

	private void validate(Object value, int depth) throws ReflectiveOperationException {
		if (value == null || depth > 32) {
			throw new IllegalArgumentException();
		}
		if (value instanceof String text && text.length() > 4096
				|| value instanceof BigDecimal number && (number.precision() > 100 || Math.abs((long) number.scale()) > 1000)) {
			throw new IllegalArgumentException();
		}
		if (value instanceof List<?> list) {
			for (var item : list) {
				validate(item, depth + 1);
			}
		} else if (value instanceof Map<?, ?> map) {
			for (var entry : map.entrySet()) {
				if (!(entry.getKey() instanceof String key) || key.length() > 256) {
					throw new IllegalArgumentException();
				}
				validate(entry.getValue(), depth + 1);
			}
		} else if (value.getClass().isRecord()) {
			for (var component : value.getClass().getRecordComponents()) {
				Object field = component.getAccessor().invoke(value);
				// These are the only intentional Java nulls; optional dashboard members must use RemehaField.
				if (field == null && (value instanceof RemehaField<?> && component.getName().equals("value")
						|| value instanceof RemehaTimestamp timestamp && timestamp.sentinel() && component.getName().equals("instant"))) {
					continue;
				}
				validate(field, depth + 1);
			}
		}
	}

	private static final class DecimalSerializer extends ValueSerializer<BigDecimal> {
		@Override
		public void serialize(BigDecimal value, JsonGenerator generator, SerializationContext context) {
			// Scale/spelling is not the wire contract; mathematical value and arbitrary precision are.
			generator.writeNumber(value.stripTrailingZeros());
		}
	}
}
