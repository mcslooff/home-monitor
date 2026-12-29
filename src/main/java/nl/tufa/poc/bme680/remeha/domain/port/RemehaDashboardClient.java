package nl.tufa.poc.bme680.remeha.domain.port;

import java.time.Instant;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;

/** One bounded, authenticated read of the whole dashboard; no retries, login or control endpoints. */
public interface RemehaDashboardClient {
	RemehaDashboard dashboard(String accessToken, Instant collectedAt);
}
