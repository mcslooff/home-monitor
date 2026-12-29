package nl.tufa.poc.bme680.remeha.domain.port;

import java.util.Optional;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotWindow;

public interface RemehaSnapshotRepository {
	enum StoreResult { STORED, REPLAY }

	/** Commit acknowledged before STORED. On an uncertain outcome retry this exact source/time/content. */
	StoreResult store(RemehaSnapshot snapshot);

	/** Latest whole successful collection, including empty lists; never merge older device/zone values. */
	Optional<RemehaSnapshot> latest(String sourceId);

	RemehaSnapshotPage history(RemehaSnapshotWindow window);
}
