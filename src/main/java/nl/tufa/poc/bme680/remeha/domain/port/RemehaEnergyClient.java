package nl.tufa.poc.bme680.remeha.domain.port;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse;

public interface RemehaEnergyClient {
	RemehaEnergyResponse energy(String token, RemehaEnergyRequest request);
}
