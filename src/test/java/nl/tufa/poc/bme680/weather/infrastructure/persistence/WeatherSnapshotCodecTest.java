package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;

class WeatherSnapshotCodecTest {
	@Test
	void testExactTokensMetadataMissingStatesAndFieldReceiptRoundTrip() {
		var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
		var receipts = new EnumMap<WeatherParameter, Instant>(WeatherParameter.class);
		var received = Instant.parse("2026-01-01T00:00:00.123456789Z");
		for (var parameter : WeatherParameter.values()) {
			values.put(parameter, new WeatherValue(null, Status.MISSING_PARAMETER));
			receipts.put(parameter, received);
		}
		values.put(WeatherParameter.ta, new WeatherValue(new BigDecimal("1.2345678901234567890123456789012345678900"), Status.PRESENT));
		values.put(WeatherParameter.R1H, new WeatherValue(BigDecimal.ZERO, Status.PRESENT));
		values.put(WeatherParameter.pwc, new WeatherValue(new BigDecimal("999"), Status.UNKNOWN_CODE));
		values.put(WeatherParameter.dd, new WeatherValue(null, Status.NULL_VALUE));
		values.put(WeatherParameter.rh, new WeatherValue(new BigDecimal("101"), Status.INVALID));
		var codec = new WeatherSnapshotCodec();
		String json = codec.encode(values, receipts);
		assertTrue(json.contains("\"number\":\"1.2345678901234567890123456789012345678900\""));
		var decoded = codec.decode(json);
		assertEquals(values, decoded.values());
		assertEquals(receipts, decoded.receipts());
		assertThrows(UnsupportedOperationException.class, () -> decoded.values().clear());
		assertThrows(IllegalStateException.class, () -> codec.decode(json.replace("\"mm\"", "\"inch\"")));
		assertThrows(IllegalStateException.class, () -> codec.decode("{}"));
	}
}
