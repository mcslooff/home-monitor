package nl.tufa.poc.bme680.remeha.infrastructure.persistence;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergySample;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;

@Repository
@RequiredArgsConstructor
public class JdbcRemehaEnergyRepository implements RemehaEnergyRepository {
	private final JdbcTemplate jdbc;
	private final PlatformTransactionManager transactions;
	private final RemehaEnergyCodec codec = new RemehaEnergyCodec();

	@Override
	public List<Schedule> schedules(String source, List<String> appliances) {
		if (appliances.isEmpty() || appliances.size() > 32 || appliances.stream().distinct().count() != appliances.size()) {
			throw new IllegalArgumentException("Invalid Remeha appliance selection");
		}
		var params = new ArrayList<Object>();
		params.add(source(source));
		appliances.forEach(a -> params.add(appliance(a)));
		String placeholders = String.join(",", java.util.Collections.nCopies(appliances.size(), "?"));
		return read(() -> jdbc.query("SELECT appliance_id,granularity,next_attempt_ms,collected_second,collected_nano,"
				+ "finalized_until_second,outcome FROM remeha_energy_poll "
				+ "WHERE source_id=? AND appliance_id IN (" + placeholders + ") LIMIT 96",
				(r, i) -> new Schedule(new String(r.getBytes(1), StandardCharsets.UTF_8),
						Granularity.valueOf(r.getString(2)), Instant.ofEpochMilli(r.getLong(3)),
						Instant.ofEpochSecond(r.getLong(4), r.getInt(5)),
						r.getObject(6) == null ? null : Instant.ofEpochSecond(r.getLong(6)),
						"SUCCESS".equals(r.getString(7)) || "EMPTY".equals(r.getString(7))), params.toArray()));
	}

	@Override
	public List<Stored> periods(RemehaEnergyRequest window, int limit) {
		if (limit < 1 || limit > RemehaEnergyAttempt.MAX_PERIODS) {
			throw new IllegalArgumentException("Invalid Remeha energy page size");
		}
		return read(() -> jdbc.query("""
				SELECT period_second,period_nano,collected_second,collected_nano,revision,encoding_version,payload
				FROM remeha_energy_period WHERE source_id=? AND appliance_id=? AND granularity=?
				AND (period_second>? OR (period_second=? AND period_nano>=?))
				AND (period_second<? OR (period_second=? AND period_nano<?))
				ORDER BY period_second,period_nano LIMIT ?
				""", (r, i) -> {
					var sample = codec.sample(r.getInt("encoding_version"), r.getBytes("payload"));
					checkIdentity(window, sample);
					if (!sample.period().timeStamp().instant().equals(Instant.ofEpochSecond(r.getLong(1), r.getInt(2)))
							|| !sample.collectedAt().equals(Instant.ofEpochSecond(r.getLong(3), r.getInt(4)))) {
						throw new RemehaCollectionFailure(Reason.STORAGE);
					}
					return new Stored(r.getLong("revision"), sample);
				}, source(window.sourceId()), appliance(window.applianceId()), window.granularity().name(),
				window.from().getEpochSecond(), window.from().getEpochSecond(), window.from().getNano(),
				window.to().getEpochSecond(), window.to().getEpochSecond(), window.to().getNano(), limit));
	}

	@Override
	public Optional<PollStatus> status(String source, String appliance, Granularity granularity) {
		return read(() -> jdbc.query("SELECT * FROM remeha_energy_poll WHERE source_id=? AND appliance_id=? AND granularity=?",
				(r, i) -> {
					var metadata = codec.metadata(r.getInt("encoding_version"), r.getBytes("payload"));
					var collected = Instant.ofEpochSecond(r.getLong("collected_second"), r.getInt("collected_nano"));
					if (!metadata.request().sourceId().equals(source) || !metadata.request().applianceId().equals(appliance)
							|| metadata.request().granularity() != granularity || !metadata.collectedAt().equals(collected)) {
						throw new RemehaCollectionFailure(Reason.STORAGE);
					}
					var count = (Integer) r.getObject("period_count");
					return new PollStatus(Outcome.valueOf(r.getString("outcome")), collected,
							Instant.ofEpochMilli(r.getLong("next_attempt_ms")), count);
				}, source(source), appliance(appliance), granularity.name()).stream().findFirst());
	}

	/** ONLY inside the shared snapshot transaction, after locking/fencing authentication -> collection. */
	void apply(RemehaEnergyAttempt attempt, Instant completedAt) {
		try {
			applyInternal(attempt, completedAt);
		} catch (RuntimeException failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.ENERGY_WRITE, failure);
			throw failure;
		}
	}

	private void applyInternal(RemehaEnergyAttempt attempt, Instant completedAt) {
		var request = attempt.request();
		Object[] key = {source(request.sourceId()), appliance(request.applianceId()), request.granularity().name()};
		var old = jdbc.query("SELECT collected_second,collected_nano FROM remeha_energy_poll "
				+ "WHERE source_id=? AND appliance_id=? AND granularity=? FOR UPDATE",
				(r, i) -> Instant.ofEpochSecond(r.getLong(1), r.getInt(2)), key);
		if (!old.isEmpty() && !old.getFirst().isBefore(attempt.collectedAt())) {
			return; // Replay or older arrival cannot roll periods/status back.
		}
		if (attempt.response() != null) {
			for (var period : attempt.response().data()) {
				storePeriod(new RemehaEnergySample(request, attempt.collectedAt(),
						attempt.response().startDateTimeUsed(), attempt.response().endDateTimeUsed(), period));
			}
		}
		var metadata = new RemehaEnergyCodec.Metadata(request, attempt.collectedAt(),
				attempt.response() == null ? RemehaField.missing() : attempt.response().startDateTimeUsed(),
				attempt.response() == null ? RemehaField.missing() : attempt.response().endDateTimeUsed());
		byte[] payload = codec.encode(metadata);
		var policy = new JdbcRemehaCollectionSettingsStore(jdbc, transactions).current();
		Instant finalized = policy.finalizedUntil(attempt);
		if (finalized != null) {
			jdbc.update("""
					UPDATE remeha_energy_poll SET finalized_until_second=?
					WHERE source_id=? AND appliance_id=? AND granularity=?
					AND (finalized_until_second IS NULL OR finalized_until_second<?)
					""", finalized.getEpochSecond(), key[0], key[1], key[2], finalized.getEpochSecond());
		}
		boolean backlog = finalized != null && finalized.isBefore(policy.bucketStart(request.granularity(), policy.effectiveNow(completedAt)));
		Instant next = completedAt.plus(backlog ? java.time.Duration.ofMinutes(policy.dashboardMinutes()) : policy.interval(request.granularity()));
		if (attempt.retryAt() != null && next.isBefore(attempt.retryAt())) {
			next = attempt.retryAt();
		}
		String outcome = attempt.failure() == null
				? attempt.response().data().isEmpty() ? "EMPTY" : "SUCCESS" : attempt.failure().name();
		Integer count = attempt.response() == null ? null : attempt.response().data().size();
		var values = new ArrayList<Object>(List.of(attempt.collectedAt().getEpochSecond(), attempt.collectedAt().getNano(),
				next.toEpochMilli(), outcome));
		values.add(count);
		values.add(payload.length);
		values.add(payload);
		values.addAll(Arrays.asList(key));
		if (old.isEmpty()) {
			jdbc.update("""
					INSERT INTO remeha_energy_poll
					(collected_second,collected_nano,next_attempt_ms,outcome,period_count,payload_bytes,payload,
					source_id,appliance_id,granularity) VALUES (?,?,?,?,?,?,?,?,?,?)
					""", values.toArray());
			if (finalized != null) {
				jdbc.update("UPDATE remeha_energy_poll SET finalized_until_second=? WHERE source_id=? AND appliance_id=? AND granularity=?",
						finalized.getEpochSecond(), key[0], key[1], key[2]);
			}
		} else {
			jdbc.update("""
					UPDATE remeha_energy_poll SET collected_second=?,collected_nano=?,next_attempt_ms=?,outcome=?,
					period_count=?,payload_bytes=?,payload=? WHERE source_id=? AND appliance_id=? AND granularity=?
					""", values.toArray());
		}
	}

	private void storePeriod(RemehaEnergySample sample) {
		codec.validate(sample);
		var request = sample.request();
		var time = sample.period().timeStamp().instant();
		Object[] key = {source(request.sourceId()), appliance(request.applianceId()), request.granularity().name(),
				time.getEpochSecond(), time.getNano()};
		var existing = jdbc.query("SELECT revision,encoding_version,payload FROM remeha_energy_period "
				+ "WHERE source_id=? AND appliance_id=? AND granularity=? AND period_second=? AND period_nano=? FOR UPDATE",
				(r, i) -> new Stored(r.getLong(1), codec.sample(r.getInt(2), r.getBytes(3))), key);
		long revision = 1;
		if (!existing.isEmpty()) {
			var previous = existing.getFirst();
			checkIdentity(request, previous.sample());
			if (!previous.sample().collectedAt().isBefore(sample.collectedAt())) {
				return;
			}
			revision = previous.revision() + (Arrays.equals(codec.encode(previous.sample().period()), codec.encode(sample.period())) ? 0 : 1);
		}
		byte[] payload = codec.encode(sample);
		var args = new ArrayList<Object>(List.of(sample.collectedAt().getEpochSecond(), sample.collectedAt().getNano(),
				revision, payload.length, payload));
		args.addAll(Arrays.asList(key));
		if (existing.isEmpty()) {
			jdbc.update("""
					INSERT INTO remeha_energy_period
					(collected_second,collected_nano,revision,payload_bytes,payload,source_id,appliance_id,granularity,period_second,period_nano)
					VALUES (?,?,?,?,?,?,?,?,?,?)
					""", args.toArray());
		} else {
			jdbc.update("""
					UPDATE remeha_energy_period SET collected_second=?,collected_nano=?,revision=?,payload_bytes=?,payload=?
					WHERE source_id=? AND appliance_id=? AND granularity=? AND period_second=? AND period_nano=?
					""", args.toArray());
		}
	}

	private void checkIdentity(RemehaEnergyRequest expected, RemehaEnergySample sample) {
		var actual = sample.request();
		if (!expected.sourceId().equals(actual.sourceId()) || !expected.applianceId().equals(actual.applianceId())
				|| expected.granularity() != actual.granularity()) {
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
	}

	private byte[] source(String source) {
		nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot.requireSourceId(source);
		return source.getBytes(StandardCharsets.US_ASCII);
	}

	private byte[] appliance(String appliance) {
		if (appliance == null || appliance.isBlank() || appliance.length() > 128) {
			throw new IllegalArgumentException("Invalid Remeha appliance identity");
		}
		return appliance.getBytes(StandardCharsets.UTF_8);
	}

	private <T> T read(Supplier<T> operation) {
		try {
			var tx = new TransactionTemplate(transactions);
			tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
			tx.setReadOnly(true);
			tx.setTimeout(5);
			return tx.execute(status -> operation.get());
		} catch (Exception failure) {
			RemehaPersistenceDiagnostics.failed(RemehaPersistenceDiagnostics.Operation.ENERGY_READ, failure);
			throw new RemehaCollectionFailure(Reason.STORAGE);
		}
	}
}
