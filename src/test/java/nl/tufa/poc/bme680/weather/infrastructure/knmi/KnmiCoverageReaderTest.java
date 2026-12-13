package nl.tufa.poc.bme680.weather.infrastructure.knmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure;

class KnmiCoverageReaderTest {
	static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");
	static final Instant TO = FROM.plusSeconds(1200);
	private final KnmiCoverageReader reader = new KnmiCoverageReader();

	@Test
	void testExactDecimalsAllFieldsAndHalfOpenWindowWithoutInventedCodeMeaning() throws IOException {
		var rows = reader.read(fixture(), FROM, TO, TO.plusSeconds(60));
		assertEquals(2, rows.size());
		assertEquals(16, rows.getFirst().values().size());
		assertEquals(new BigDecimal("10.123456789012345"), rows.getFirst().values().get(WeatherParameter.ta).number());
		assertEquals(BigDecimal.ZERO, rows.getFirst().values().get(WeatherParameter.dd).number());
		assertEquals(Status.PRESENT, rows.getFirst().values().get(WeatherParameter.dd).status());
		assertEquals(Status.UNKNOWN_CODE, rows.get(1).values().get(WeatherParameter.dd).status());
		assertEquals(new BigDecimal("990"), rows.get(1).values().get(WeatherParameter.dd).number());
		assertEquals(Status.UNKNOWN_CODE, rows.get(1).values().get(WeatherParameter.pwc).status());
		assertEquals(Status.PRESENT, rows.getFirst().values().get(WeatherParameter.pwc).status());
		assertEquals(Status.NULL_VALUE, rows.get(1).values().get(WeatherParameter.ta).status());
		assertEquals(new BigDecimal("-0.2"), rows.getFirst().values().get(WeatherParameter.qg).number());
		assertEquals(TO.plusSeconds(60), rows.getFirst().receivedAt());
		assertThrows(UnsupportedOperationException.class, () -> rows.getFirst().values().clear());
	}

	@Test
	void testMissingParameterNullInvalidAndZeroAreDifferent() throws IOException {
		var bytes = changed(root -> {
			((ObjectNode) root.at("/coverages/0/ranges")).remove("ta");
			((ObjectNode) root.at("/coverages/0/ranges/rh")).putArray("values").add(101).addNull().add(0);
			((ObjectNode) root.at("/coverages/0/ranges/pwc")).putArray("values").add(1.5).add(87).add(0);
		});
		var rows = reader.read(bytes, FROM, TO, TO);
		assertEquals(Status.MISSING_PARAMETER, rows.getFirst().values().get(WeatherParameter.ta).status());
		assertNull(rows.getFirst().values().get(WeatherParameter.ta).number());
		assertEquals(Status.INVALID, rows.getFirst().values().get(WeatherParameter.rh).status());
		assertEquals(Status.NULL_VALUE, rows.get(1).values().get(WeatherParameter.rh).status());
		assertEquals(Status.INVALID, rows.getFirst().values().get(WeatherParameter.pwc).status());
		assertEquals(new BigDecimal("87"), rows.get(1).values().get(WeatherParameter.pwc).number());
		assertEquals(Status.PRESENT, rows.getFirst().values().get(WeatherParameter.R1H).status());
	}

	@Test
	void testRejectsWrongStationCoordinatesUnitsIntervalsAndArrayDimensions() throws IOException {
		assertBad(root -> ((ObjectNode) root.at("/coverages/0")).put("eumetnet:locationId", "other-station"));
		assertBad(root -> ((ObjectNode) root.at("/coverages/0/domain/axes/x")).putArray("values").add(5));
		assertBad(root -> ((ObjectNode) root.at("/parameters/ta/unit/symbol")).put("value", "K"));
		assertBad(root -> ((ObjectNode) root.at("/parameters/ta/measurementType")).put("duration", "-PT10M"));
		assertBad(root -> ((ObjectNode) root.at("/coverages/0/ranges/ta")).putArray("shape").add(1).add(3).add(1));
		assertBad(root -> ((ObjectNode) root.at("/coverages/0/ranges/ta")).putArray("values").add(1));
		assertBad(root -> ((ObjectNode) root.at("/referencing/0/system")).put("id", "other-crs"));
	}

	@Test
	void testRejectsDuplicateOutOfWindowTimesAndMalformedJsonWithoutPayloadInFailure() throws IOException {
		assertBad(root -> ((ObjectNode) root.at("/coverages/0/domain/axes/t"))
				.putArray("values").add(FROM.toString()).add(FROM.toString()).add(TO.toString()));
		assertBad(root -> ((ObjectNode) root.at("/coverages/0/domain/axes/t"))
				.putArray("values").add(FROM.minusSeconds(600).toString()).add(FROM.toString()).add(TO.toString()));
		var failure = assertThrows(WeatherReadFailure.class,
				() -> reader.read("private-payload".getBytes(java.nio.charset.StandardCharsets.UTF_8), FROM, TO, TO));
		assertEquals("Weather read unavailable: RESPONSE", failure.getMessage());
		assertNull(failure.getCause());
	}

	@Test
	void testEmptyCollectionIsNotAnApiFailure() throws IOException {
		var bytes = changed(root -> root.putArray("coverages"));
		assertEquals(0, reader.read(bytes, FROM, TO, TO).size());
	}

	private void assertBad(Consumer<ObjectNode> change) throws IOException {
		byte[] bytes = changed(change);
		assertThrows(WeatherReadFailure.class, () -> reader.read(bytes, FROM, TO, TO));
	}

	private byte[] changed(Consumer<ObjectNode> change) throws IOException {
		var mapper = JsonMapper.builder().build();
		var root = (ObjectNode) mapper.readTree(fixture());
		change.accept(root);
		return mapper.writeValueAsBytes(root);
	}

	static byte[] fixture() throws IOException {
		try (var input = KnmiCoverageReaderTest.class.getResourceAsStream("/weather/rotterdam-synthetic.json")) {
			return input.readAllBytes();
		}
	}
}
