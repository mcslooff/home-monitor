package nl.tufa.poc.bme680.remeha.application;

import java.util.Optional;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotWindow;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository.StoreResult;

/** Explicit application ports only. No polling, provider calls, retries or implicit authentication. */
@RequiredArgsConstructor
public final class RemehaSnapshots {
	private final RemehaSnapshotRepository repository;

	public StoreResult store(RemehaSnapshot snapshot) {
		return repository.store(snapshot);
	}

	public Optional<RemehaSnapshot> latest(String sourceId) {
		return repository.latest(sourceId);
	}

	public RemehaSnapshotPage history(RemehaSnapshotWindow window) {
		return repository.history(window);
	}
}
