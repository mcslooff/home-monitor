package nl.tufa.poc.bme680.remeha;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaResponseReader;

public final class RemehaSnapshotFixtures {
	private RemehaSnapshotFixtures() { }

	public static RemehaSnapshot snapshot(Instant collected) {
		try (var stream = RemehaSnapshotFixtures.class.getResourceAsStream("/remeha/dashboard.json")) {
			return new RemehaSnapshot("fixture-source", new RemehaResponseReader().dashboard(stream.readAllBytes(), collected));
		} catch (IOException failure) {
			throw new IllegalStateException("Missing synthetic fixture");
		}
	}

	public static RemehaSnapshot json(String json, Instant collected) {
		return new RemehaSnapshot("fixture-source",
				new RemehaResponseReader().dashboard(json.getBytes(StandardCharsets.UTF_8), collected));
	}
}
