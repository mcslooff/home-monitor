package nl.tufa.poc.bme680.remeha.infrastructure.api;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;

/** Fixed HTTPS origin, dashboard GET only, no redirects, retries or login. */
public final class RemehaHttpDashboardClient implements RemehaDashboardClient {
	private static final URI PROVIDER = URI.create("https://api.bdrthermea.net/Mobile/api/homes/dashboard");
	private final URI endpoint;
	private final RemehaHttpGet transport;
	private final RemehaResponseReader reader = new RemehaResponseReader();

	public RemehaHttpDashboardClient() {
		this(PROVIDER, Duration.ofSeconds(15));
	}

	RemehaHttpDashboardClient(URI endpoint, Duration budget) {
		this.endpoint = endpoint;
		this.transport = new RemehaHttpGet(budget);
	}

	@Override
	public RemehaDashboard dashboard(String accessToken, Instant collectedAt) {
		var diagnostics = RemehaRequestDiagnostics.dashboard();
		byte[] body = transport.get(accessToken, URI.create(endpoint + "?t=" + collectedAt.getEpochSecond()), diagnostics);
		try {
			var dashboard = reader.dashboard(body, collectedAt);
			diagnostics.completed();
			return dashboard;
		} catch (InvalidRemehaResponseException failure) {
			diagnostics.decodeFailed(failure);
			throw new RemehaCollectionFailure(RemehaCollectionFailure.Reason.RESPONSE);
		}
	}
}
