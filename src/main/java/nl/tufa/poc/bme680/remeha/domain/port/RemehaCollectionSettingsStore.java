package nl.tufa.poc.bme680.remeha.domain.port;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;

public interface RemehaCollectionSettingsStore {
	RemehaCollectionSettings current();
	void save(RemehaCollectionSettings settings);
}
