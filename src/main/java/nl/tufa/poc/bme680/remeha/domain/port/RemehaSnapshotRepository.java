package nl.tufa.poc.bme680.remeha.domain.port;

import java.util.Optional;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaOverviewWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotOverview;

public interface RemehaSnapshotRepository {
	enum StoreResult { STORED, REPLAY }

	/** Commit acknowledged before STORED. On an uncertain outcome retry this exact source/time/content. */
	StoreResult store(RemehaSnapshot snapshot);

	/** Latest whole successful collection, including empty lists; never merge older device/zone values. */
	Optional<RemehaSnapshot> latest(String sourceId);

	RemehaSnapshotPage history(RemehaSnapshotWindow window);

	/** All snapshots in the selected window within fixed budgets, or an explicit refusal without payload reads. */
	RemehaSnapshotOverview overview(RemehaOverviewWindow window);
}
