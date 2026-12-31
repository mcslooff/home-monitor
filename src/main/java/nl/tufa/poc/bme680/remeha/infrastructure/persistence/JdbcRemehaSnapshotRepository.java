package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaOverviewWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotOverview;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotOverview.Status;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository;

@Repository
@RequiredArgsConstructor
public class JdbcRemehaSnapshotRepository implements RemehaSnapshotRepository {
	public static final int MAX_PAGE_BYTES = 8 * 1024 * 1024;
	private final JdbcTemplate jdbc;
	private final PlatformTransactionManager transactions;
	private final RemehaSnapshotCodec codec = new RemehaSnapshotCodec();

	@Override
	public StoreResult store(RemehaSnapshot snapshot) {
		return storeGuarded(snapshot, () -> true).orElseThrow();
	}

	/** Package-private collection boundary: guard and payload share the same transaction, including replay. */
	Optional<StoreResult> storeGuarded(RemehaSnapshot snapshot, Supplier<Boolean> guard) {
		byte[] payload = codec.encode(snapshot);
		var collected = snapshot.dashboard().collectedAt();
		try {
			return transaction(false, () -> {
				if (!guard.get()) {
					return Optional.empty();
				}
				jdbc.update("""
						INSERT INTO remeha_dashboard_snapshot
						(source_id,collected_second,collected_nano,encoding_version,payload_bytes,payload)
						VALUES (?,?,?,1,?,?)
						""", source(snapshot.sourceId()), collected.getEpochSecond(), collected.getNano(), payload.length, payload);
				return Optional.of(StoreResult.STORED);
			});
		} catch (DuplicateKeyException duplicate) {
			try {
				return transaction(false, () -> {
					if (!guard.get()) {
						return Optional.empty();
					}
					var existing = jdbc.query("""
							SELECT payload FROM remeha_dashboard_snapshot
							WHERE source_id=? AND collected_second=? AND collected_nano=?
							""", (r, i) -> r.getBytes(1), source(snapshot.sourceId()), collected.getEpochSecond(), collected.getNano());
					if (existing.size() != 1) {
						throw new RemehaSnapshotFailure(Reason.STORAGE);
					}
					if (!Arrays.equals(payload, existing.getFirst())) {
						throw new RemehaSnapshotFailure(Reason.CONFLICT);
					}
					return Optional.of(StoreResult.REPLAY);
				});
			} catch (RemehaSnapshotFailure failure) {
				RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SNAPSHOT_REPLAY, failure);
				throw failure;
			} catch (Exception failure) {
				RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SNAPSHOT_REPLAY, failure);
				throw new RemehaSnapshotFailure(Reason.STORAGE);
			}
		} catch (Exception failure) {
			// Commit may already have succeeded: the caller must retry the exact snapshot, never re-poll under this identity.
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SNAPSHOT_WRITE, failure);
			throw new RemehaSnapshotFailure(Reason.STORAGE);
		}
	}

	@Override
	public Optional<RemehaSnapshot> latest(String sourceId) {
		byte[] source = source(sourceId);
		return read(() -> jdbc.query("""
				SELECT collected_second,collected_nano,encoding_version,payload
				FROM remeha_dashboard_snapshot WHERE source_id=?
				ORDER BY collected_second DESC,collected_nano DESC LIMIT 1
				""", (r, i) -> codec.decode(sourceId, Instant.ofEpochSecond(r.getLong(1), r.getInt(2)),
						r.getInt(3), r.getBytes(4)), source).stream().findFirst());
	}

	@Override
	public RemehaSnapshotPage history(RemehaSnapshotWindow window) {
		return read(() -> page(window));
	}

	@Override
	public RemehaSnapshotOverview overview(RemehaOverviewWindow window) {
		return read(() -> {
			var from = window.from();
			var to = window.to();
			// Metadata first, in the same repeatable-read transaction as the payload batch.
			var headers = jdbc.query("""
					SELECT collected_second,collected_nano,payload_bytes FROM remeha_dashboard_snapshot
					WHERE source_id=?
					AND (collected_second>? OR (collected_second=? AND collected_nano>=?))
					AND (collected_second<? OR (collected_second=? AND collected_nano<?))
					ORDER BY collected_second DESC,collected_nano DESC LIMIT ?
					""", (r, i) -> new Header(Instant.ofEpochSecond(r.getLong(1), r.getInt(2)), r.getInt(3)),
					source(window.sourceId()), from.getEpochSecond(), from.getEpochSecond(), from.getNano(),
					to.getEpochSecond(), to.getEpochSecond(), to.getNano(), RemehaOverviewWindow.MAX_SNAPSHOTS + 1);
			if (headers.size() > RemehaOverviewWindow.MAX_SNAPSHOTS) {
				return new RemehaSnapshotOverview(Status.ROW_LIMIT, List.of());
			}
			long bytes = 0;
			for (var header : headers) {
				if (header.bytes() < 2 || header.bytes() > RemehaSnapshotCodec.MAX_BYTES) {
					throw new RemehaSnapshotFailure(Reason.CORRUPT);
				}
				bytes += header.bytes();
			}
			if (bytes > RemehaOverviewWindow.MAX_BYTES) {
				return new RemehaSnapshotOverview(Status.BYTE_LIMIT, List.of());
			}
			if (headers.isEmpty()) return new RemehaSnapshotOverview(Status.COMPLETE, List.of());
			var rows = jdbc.query("""
					SELECT collected_second,collected_nano,encoding_version,payload FROM remeha_dashboard_snapshot
					WHERE source_id=?
					AND (collected_second>? OR (collected_second=? AND collected_nano>=?))
					AND (collected_second<? OR (collected_second=? AND collected_nano<?))
					ORDER BY collected_second DESC,collected_nano DESC LIMIT ?
					""", (r, i) -> {
						byte[] payload = r.getBytes(4);
						var at = Instant.ofEpochSecond(r.getLong(1), r.getInt(2));
						if (i >= headers.size() || payload == null || payload.length != headers.get(i).bytes()
								|| !at.equals(headers.get(i).collected())) {
							throw new RemehaSnapshotFailure(Reason.CORRUPT);
						}
						return codec.decode(window.sourceId(), at, r.getInt(3), payload);
					},
					source(window.sourceId()), from.getEpochSecond(), from.getEpochSecond(), from.getNano(),
					to.getEpochSecond(), to.getEpochSecond(), to.getNano(), RemehaOverviewWindow.MAX_SNAPSHOTS);
			if (rows.size() != headers.size()) throw new RemehaSnapshotFailure(Reason.CORRUPT);
			return new RemehaSnapshotOverview(Status.COMPLETE, rows);
		});
	}

	private RemehaSnapshotPage page(RemehaSnapshotWindow window) {
		var from = window.from();
		var upper = window.upperExclusive();
		var headers = jdbc.query("""
				SELECT collected_second,collected_nano,payload_bytes FROM remeha_dashboard_snapshot
				WHERE source_id=?
				AND (collected_second>? OR (collected_second=? AND collected_nano>=?))
				AND (collected_second<? OR (collected_second=? AND collected_nano<?))
				ORDER BY collected_second DESC,collected_nano DESC LIMIT ?
				""", (r, i) -> new Header(Instant.ofEpochSecond(r.getLong(1), r.getInt(2)), r.getInt(3)),
				source(window.sourceId()), from.getEpochSecond(), from.getEpochSecond(), from.getNano(),
				upper.getEpochSecond(), upper.getEpochSecond(), upper.getNano(), window.limit() + 1);
		var selected = new ArrayList<Header>();
		int bytes = 0;
		for (var header : headers) {
			if (header.bytes() < 2 || header.bytes() > RemehaSnapshotCodec.MAX_BYTES) {
				throw new RemehaSnapshotFailure(Reason.CORRUPT);
			}
			if (selected.size() == window.limit() || bytes + header.bytes() > MAX_PAGE_BYTES) {
				break;
			}
			selected.add(header);
			bytes += header.bytes();
		}
		if (selected.isEmpty()) {
			return new RemehaSnapshotPage(List.of(), null);
		}
		var parameters = new ArrayList<Object>();
		parameters.add(source(window.sourceId()));
		var keys = new ArrayList<String>();
		for (var header : selected) {
			keys.add("(collected_second=? AND collected_nano=?)");
			parameters.add(header.collected().getEpochSecond());
			parameters.add(header.collected().getNano());
		}
		// At most twenty immutable rows in one batch, never one query per entity/field.
		var rows = jdbc.query("SELECT collected_second,collected_nano,encoding_version,payload "
				+ "FROM remeha_dashboard_snapshot WHERE source_id=? AND (" + String.join(" OR ", keys) + ")",
				(r, i) -> codec.decode(window.sourceId(), Instant.ofEpochSecond(r.getLong(1), r.getInt(2)),
						r.getInt(3), r.getBytes(4)), parameters.toArray());
		var byTime = new HashMap<Instant, RemehaSnapshot>();
		rows.forEach(row -> byTime.put(row.dashboard().collectedAt(), row));
		if (byTime.size() != selected.size()) {
			throw new RemehaSnapshotFailure(Reason.CORRUPT);
		}
		var ordered = selected.stream().map(header -> byTime.get(header.collected())).toList();
		return new RemehaSnapshotPage(ordered, headers.size() > selected.size() ? selected.getLast().collected() : null);
	}

	private <T> T read(Supplier<T> operation) {
		try {
			return transaction(true, operation);
		} catch (RemehaSnapshotFailure failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SNAPSHOT_READ, failure);
			throw failure;
		} catch (Exception failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.SNAPSHOT_READ, failure);
			throw new RemehaSnapshotFailure(Reason.READ);
		}
	}

	private <T> T transaction(boolean readOnly, Supplier<T> operation) {
		var transaction = new TransactionTemplate(transactions);
		transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		transaction.setReadOnly(readOnly);
		transaction.setTimeout(5);
		return transaction.execute(status -> operation.get());
	}

	private byte[] source(String sourceId) {
		RemehaSnapshot.requireSourceId(sourceId);
		return sourceId.getBytes(StandardCharsets.US_ASCII);
	}

	private record Header(Instant collected, int bytes) { }
}
