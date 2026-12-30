package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergySample;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaTimestamp;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;

/** Separate version-1 typed JSON; exact decimal values and explicit missing/null are not SQL DOUBLEs. */
final class RemehaEnergyCodec {
	static final int MAX_BYTES = 32768;
	private final JsonMapper mapper = JsonMapper.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(4096)
					.maxNameLength(256).maxNumberLength(1100).build())
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
			.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
			.addModule(new SimpleModule().addSerializer(BigDecimal.class, new DecimalSerializer())).build();

	record Metadata(RemehaEnergyRequest request, Instant collectedAt,
			RemehaField<RemehaTimestamp> startDateTimeUsed, RemehaField<RemehaTimestamp> endDateTimeUsed) { }

	byte[] encode(Object value) {
		try {
			byte[] bytes = mapper.writeValueAsBytes(value);
			if (bytes.length > MAX_BYTES) {
				throw new IllegalArgumentException();
			}
			return bytes;
		} catch (Exception failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.ENERGY_ENCODE, failure);
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
	}

	RemehaEnergySample sample(int version, byte[] bytes) {
		var sample = decode(version, bytes, RemehaEnergySample.class);
		validate(sample);
		return sample;
	}

	Metadata metadata(int version, byte[] bytes) {
		var value = decode(version, bytes, Metadata.class);
		if (value.request() == null || value.collectedAt() == null
				|| value.startDateTimeUsed() == null || value.endDateTimeUsed() == null) {
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
		return value;
	}

	void validate(RemehaEnergySample sample) {
		try {
			var period = sample.period();
			new RemehaEnergyAttempt(sample.request(), sample.collectedAt(),
					new RemehaEnergyResponse(sample.startDateTimeUsed(), sample.endDateTimeUsed(), List.of(period)), null, null);
			for (var field : List.of(period.heatingEnergyConsumed(), period.hotWaterEnergyConsumed(),
					period.coolingEnergyConsumed(), period.heatingEnergyDelivered(),
					period.hotWaterEnergyDelivered(), period.coolingEnergyDelivered())) {
				BigDecimal value = field.value();
				if (value != null && (value.precision() > 100 || Math.abs((long) value.scale()) > 1000)) {
					throw new IllegalArgumentException();
				}
			}
		} catch (Exception failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.ENERGY_ENCODE, failure);
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
	}

	private <T> T decode(int version, byte[] bytes, Class<T> type) {
		try {
			if (version != 1 || bytes == null || bytes.length < 2 || bytes.length > MAX_BYTES) {
				throw new IllegalArgumentException();
			}
			return mapper.readValue(bytes, type);
		} catch (Exception failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.ENERGY_DECODE, failure);
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
	}

	private static final class DecimalSerializer extends ValueSerializer<BigDecimal> {
		@Override
		public void serialize(BigDecimal value, JsonGenerator generator, SerializationContext context) {
			generator.writeNumber(value.stripTrailingZeros());
		}
	}
}
