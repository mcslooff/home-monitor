package nl.tufa.poc.bme680.remeha.infrastructure.api;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;

/** UTC instants are encoded as UTC, never naive local wall time with a literal Z appended. */
public final class RemehaHttpEnergyClient implements RemehaEnergyClient {
	private static final URI PROVIDER = URI.create("https://api.bdrthermea.net/Mobile/api/");
	private final URI base;
	private final RemehaHttpGet transport;
	private final RemehaResponseReader reader = new RemehaResponseReader();

	public RemehaHttpEnergyClient() {
		this(PROVIDER, Duration.ofSeconds(15));
	}

	// Permitted-operation loopback fixture seam only.
	RemehaHttpEnergyClient(URI base, Duration budget) {
		this.base = base;
		this.transport = new RemehaHttpGet(budget);
	}

	@Override
	public RemehaEnergyResponse energy(String token, RemehaEnergyRequest request) {
		var diagnostics = RemehaRequestDiagnostics.energy(request);
		byte[] body = transport.get(token, endpoint(base, request), diagnostics);
		try {
			var response = reader.energy(body);
			diagnostics.completed();
			return response;
		} catch (InvalidRemehaResponseException failure) {
			diagnostics.decodeFailed(failure);
			throw new RemehaCollectionFailure(RemehaCollectionFailure.Reason.RESPONSE);
		}
	}

	static URI endpoint(URI base, RemehaEnergyRequest request) {
		String appliance = encode(request.applianceId()).replace(".", "%2E");
		return base.resolve("appliances/" + appliance + "/energyconsumption/"
				+ request.granularity().name().toLowerCase(Locale.ROOT) + "?startDate="
				+ encode(request.from().toString()) + "&endDate=" + encode(request.to().toString()));
	}

	private static String encode(String text) {
		return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
	}
}
