package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.weather.domain.model.StoredWeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherHistoryPage;
import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.model.WeatherSource;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherRepository;
import nl.tufa.poc.bme680.weather.domain.port.InvalidWeatherInputException;

@Repository
@RequiredArgsConstructor
public class JpaWeatherRepositoryAdapter implements WeatherRepository {
	private final SpringDataWeatherObservationRepository observations;
	private final SpringDataWeatherConflictRepository conflicts;
	private final PlatformTransactionManager transactions;
	private final WeatherSnapshotCodec codec = new WeatherSnapshotCodec();

	@Override
	public StoreResult store(WeatherObservation observation) {
		validate(observation);
		try {
			return transaction(false).execute(status -> merge(observation));
		} catch (RuntimeException ex) {
			throw new WeatherPersistenceFailure();
		}
	}

	private StoreResult merge(WeatherObservation incoming) {
		var measured = local(incoming.measuredAt());
		var received = local(incoming.receivedAt());
		// Validated INSERT IGNORE avoids broad upsert UPDATE checks; the following read locks this weather row.
		observations.ensureRow(measured, received);
		var entity = observations.lockRow(measured).orElseThrow();
		if ("{}".equals(entity.getReadings())) {
			var receipts = new EnumMap<WeatherParameter, Instant>(WeatherParameter.class);
			incoming.values().keySet().forEach(parameter -> receipts.put(parameter, incoming.receivedAt()));
			entity.initialize(codec.encode(incoming.values(), receipts));
			return StoreResult.STORED;
		}
		requireSource(entity);
		var existing = codec.decode(entity.getReadings());
		var values = new EnumMap<WeatherParameter, WeatherValue>(WeatherParameter.class);
		values.putAll(existing.values());
		var receipts = new EnumMap<WeatherParameter, Instant>(WeatherParameter.class);
		receipts.putAll(existing.receipts());
		boolean supplemented = false;
		boolean conflict = false;
		for (var parameter : WeatherParameter.values()) {
			var old = values.get(parameter);
			var candidate = incoming.values().get(parameter);
			if (!usable(candidate)) {
				continue; // NULL/invalid/missing never erase a value or its original missing-state evidence.
			}
			if (!usable(old)) {
				values.put(parameter, candidate);
				receipts.put(parameter, incoming.receivedAt());
				supplemented = true;
			} else if (old.number().compareTo(candidate.number()) != 0) {
				String fingerprint = fingerprint(candidate);
				if (!conflicts.existsByObservationIdAndParameterNameAndFingerprint(entity.getId(), parameter.name(), fingerprint)) {
					conflicts.save(WeatherConflictEntity.builder().observationId(entity.getId())
							.parameterName(parameter.name()).originalValue(old.number().toString())
							.originalStatus(old.status().name()).candidateValue(candidate.number().toString())
							.candidateStatus(candidate.status().name()).candidateReceivedAt(received)
							.fingerprint(fingerprint).build());
					conflict = true;
				}
			}
		}
		if (supplemented) {
			entity.supplement(codec.encode(values, receipts), received);
		}
		if (supplemented && conflict) {
			return StoreResult.SUPPLEMENTED_WITH_CONFLICT;
		}
		return supplemented ? StoreResult.SUPPLEMENTED : conflict ? StoreResult.CONFLICT : StoreResult.UNCHANGED;
	}

	@Override
	public Optional<StoredWeatherObservation> find(Instant measuredAt) {
		wholeSecond(measuredAt);
		try {
			return transaction(true).execute(status -> observations.findRow(local(measuredAt)).map(this::stored));
		} catch (RuntimeException ex) {
			throw new WeatherPersistenceFailure();
		}
	}

	@Override
	public Optional<StoredWeatherObservation> latest() {
		try {
			return transaction(true).execute(status -> observations.latest().map(this::stored));
		} catch (RuntimeException ex) {
			throw new WeatherPersistenceFailure();
		}
	}

	@Override
	public WeatherHistoryPage history(Instant from, Instant to, Instant after, int limit) {
		wholeSecond(from);
		wholeSecond(to);
		if (!from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(366)) > 0
				|| limit < 1 || limit > 600) {
			throw new InvalidWeatherInputException("Invalid bounded weather window");
		}
		if (after != null) {
			wholeSecond(after);
			if (after.isBefore(from) || !after.isBefore(to)) {
				throw new InvalidWeatherInputException("Invalid weather cursor");
			}
		}
		try {
			return transaction(true).execute(status -> {
				var rows = observations.history(local(from), local(to), after == null ? null : local(after), limit + 1);
				boolean more = rows.size() > limit;
				List<StoredWeatherObservation> page = rows.stream().limit(limit).map(this::stored).toList();
				return new WeatherHistoryPage(page, more ? page.getLast().observation().measuredAt() : null);
			});
		} catch (RuntimeException ex) {
			throw new WeatherPersistenceFailure();
		}
	}

	private StoredWeatherObservation stored(WeatherObservationEntity entity) {
		requireSource(entity);
		var snapshot = codec.decode(entity.getReadings());
		var source = new WeatherSource(entity.getProvider(), entity.getCollection(), entity.getStationId(),
				entity.getStationName(), entity.getLatitude(), entity.getLongitude(), entity.getContractVersion());
		return new StoredWeatherObservation(source, new WeatherObservation(entity.getStationId(),
				entity.getMeasuredAt().toInstant(ZoneOffset.UTC), entity.getReceivedAt().toInstant(ZoneOffset.UTC),
				snapshot.values()), entity.getLastSupplementedAt() == null ? null
						: entity.getLastSupplementedAt().toInstant(ZoneOffset.UTC), snapshot.receipts());
	}

	private void requireSource(WeatherObservationEntity entity) {
		var source = WeatherSource.ROTTERDAM;
		if (entity.getContractVersion() != source.contractVersion() || !source.name().equals(entity.getStationName())
				|| entity.getLatitude().compareTo(source.latitude()) != 0 || entity.getLongitude().compareTo(source.longitude()) != 0) {
			throw new IllegalStateException("Weather source contract mismatch");
		}
	}

	private void validate(WeatherObservation observation) {
		if (observation == null || !WeatherSource.ROTTERDAM.stationId().equals(observation.stationId())) {
			throw new InvalidWeatherInputException("Unsupported weather source");
		}
		wholeSecond(observation.measuredAt());
		if (observation.receivedAt() == null) {
			throw new InvalidWeatherInputException("Missing weather receipt time");
		}
		local(observation.receivedAt());
		if (observation.values().size() != WeatherParameter.values().length) {
			throw new InvalidWeatherInputException("Incomplete weather status map");
		}
		for (var parameter : WeatherParameter.values()) {
			var value = observation.values().get(parameter);
			if (value == null || value.status() == null || usable(value) && value.number() == null
					|| (value.status() == Status.NULL_VALUE || value.status() == Status.MISSING_PARAMETER) && value.number() != null
					|| value.number() != null && (value.number().precision() > 1000 || value.number().toString().length() > 1100)) {
				throw new InvalidWeatherInputException("Invalid weather value representation");
			}
		}
	}

	private boolean usable(WeatherValue value) {
		return value.status() == Status.PRESENT || value.status() == Status.UNKNOWN_CODE;
	}

	private String fingerprint(WeatherValue candidate) {
		try {
			String canonical = candidate.status().name() + ":" + candidate.number().stripTrailingZeros().toString();
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.US_ASCII)));
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Required SHA-256 unavailable");
		}
	}

	private void wholeSecond(Instant value) {
		if (value == null || value.getNano() != 0) {
			throw new InvalidWeatherInputException("Weather key/window requires whole UTC seconds");
		}
		local(value);
	}

	private LocalDateTime local(Instant value) {
		try {
			var local = LocalDateTime.ofInstant(value.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
			if (local.getYear() < 1000 || local.getYear() > 9999) {
				throw new InvalidWeatherInputException("Weather time outside database range");
			}
			return local;
		} catch (DateTimeException ex) {
			throw new InvalidWeatherInputException("Weather time outside database range");
		}
	}

	private TransactionTemplate transaction(boolean readOnly) {
		var transaction = new TransactionTemplate(transactions);
		transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		transaction.setReadOnly(readOnly);
		transaction.setTimeout(2);
		return transaction;
	}
}
