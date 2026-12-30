package nl.tufa.poc.bme680.remeha.infrastructure.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;

class RemehaHttpEnergyClientTest {
	@Test
	void testEndpointKeepsExactUtcInstantsAndThreeReadOnlyGranularities() {
		var base = URI.create("https://api.bdrthermea.net/Mobile/api/");
		var now = Instant.parse("2026-03-29T01:30:00Z");
		for (var granularity : Granularity.values()) {
			var request = RemehaEnergyRequest.recent("fixture", "synthetic appliance", granularity, now);
			var uri = RemehaHttpEnergyClient.endpoint(base, request);
			assertEquals(base.getHost(), uri.getHost());
			assertTrue(uri.getRawPath().contains("synthetic%20appliance/energyconsumption/"));
			Map<String, String> query = Stream.of(uri.getRawQuery().split("&")).map(p -> p.split("=", 2))
					.collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
			assertEquals(request.from(), Instant.parse(query.get("startDate")));
			assertEquals(request.to(), Instant.parse(query.get("endDate")));
			assertEquals(2, query.size());
		}
	}
}
