package nl.tufa.poc.bme680.weather.infrastructure.persistence;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.weather.application.WeatherImportPlanner;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportLease;
import nl.tufa.poc.bme680.weather.domain.model.WeatherImportStatus;
import nl.tufa.poc.bme680.weather.domain.port.WeatherImportControl;
import nl.tufa.poc.bme680.weather.domain.port.WeatherPersistenceFailure;

@Repository
@RequiredArgsConstructor
public class JpaWeatherImportControl implements WeatherImportControl {
	private final SpringDataWeatherImportControlRepository repository;
	private final PlatformTransactionManager transactions;
	private final WeatherImportPlanner planner = new WeatherImportPlanner();
	private final WeatherImportProgressCodec codec = new WeatherImportProgressCodec();
	private static final Set<String> REASONS = Set.of("DISABLED", "UNCONFIGURED", "AUTHENTICATION", "PAUSED",
			"BUSY", "REMOTE", "TRANSPORT", "RESPONSE", "WINDOW", "STORAGE", "INTERRUPTED");

	@Override
	public Optional<WeatherImportLease> claim(Instant now) {
		return transaction(false, () -> {
			var entity = repository.locked().orElseThrow();
			var progress = codec.decode(entity.getCheckpoint());
			if (progress.authenticationBlocked() || progress.blockedUntil() != null && now.isBefore(progress.blockedUntil())
					|| before(now, entity.getNextAttemptAt()) || before(now, entity.getLeaseUntil())) {
				return Optional.empty();
			}
			if (progress.activatedAt() == null) {
				progress = planner.initialize(now);
				entity.checkpoint(codec.encode(progress));
			}
			var planned = planner.plan(progress, now);
			if (planned.isEmpty()) {
				return Optional.empty();
			}
			var window = planned.get();
			String token = UUID.randomUUID().toString();
			entity.checkpoint(codec.encode(progress.toBuilder().pending(window).build()));
			entity.reserve(token, local(now.plus(WeatherImportPlanner.LEASE_DURATION)),
					local(now.plus(WeatherImportPlanner.REQUEST_SPACING)));
			return Optional.of(new WeatherImportLease(token, window, now.plus(WeatherImportPlanner.LEASE_DURATION)));
		});
	}

	@Override
	public void complete(WeatherImportLease lease, Instant now, Instant goodMeasuredAt, boolean skipped) {
		transaction(false, () -> {
			var entity = owned(lease, now);
			var progress = codec.decode(entity.getCheckpoint());
			entity.checkpoint(codec.encode(planner.complete(progress, lease.window(), now, goodMeasuredAt, skipped)));
			entity.release(local(max(instant(entity.getNextAttemptAt()), now.plus(WeatherImportPlanner.REQUEST_SPACING))));
			return null;
		});
	}

	@Override
	public void failed(WeatherImportLease lease, Instant now, String reason, Instant retryAt, boolean authenticationBlocked) {
		transaction(false, () -> {
			var entity = owned(lease, now);
			var progress = codec.decode(entity.getCheckpoint());
			String safeReason = reason != null && (REASONS.contains(reason)
					|| reason.matches("(REMOTE|AUTHENTICATION|RESPONSE)_HTTP_[1-5][0-9]{2}")) ? reason : "STORAGE";
			int failures = Math.min(3, progress.consecutiveFailures() + 1);
			Instant next = now.plusSeconds(600L << failures);
			if (retryAt != null) {
				next = max(next, retryAt);
			}
			entity.checkpoint(codec.encode(progress.toBuilder().lastFailure(safeReason).lastFailureAt(now).blockedUntil(next)
					.consecutiveFailures(failures)
					.authenticationBlocked(authenticationBlocked || safeReason.startsWith("AUTHENTICATION")).build()));
			// Full Instant pause is also retained in JSON, including beyond DATETIME's range.
			entity.release(local(max(instant(entity.getNextAttemptAt()), next)));
			return null;
		});
	}

	@Override
	public WeatherImportStatus status() {
		return transaction(true, () -> {
			var entity = repository.findById(1L).orElseThrow();
			var progress = codec.decode(entity.getCheckpoint());
			return new WeatherImportStatus(progress, max(instant(entity.getNextAttemptAt()), progress.blockedUntil()),
					instant(entity.getLeaseUntil()));
		});
	}

	private WeatherImportControlEntity owned(WeatherImportLease lease, Instant now) {
		var entity = repository.locked().orElseThrow();
		if (!lease.token().equals(entity.getLeaseOwner()) || !before(now, entity.getLeaseUntil())) {
			throw new IllegalStateException("Weather import lease unavailable");
		}
		return entity;
	}

	private boolean before(Instant now, LocalDateTime time) {
		return time != null && now.isBefore(instant(time));
	}

	private Instant instant(LocalDateTime value) {
		return value == null ? null : value.toInstant(ZoneOffset.UTC);
	}

	private Instant max(Instant a, Instant b) {
		return b == null ? a : a == null || b.isAfter(a) ? b : a;
	}

	private LocalDateTime local(Instant value) {
		// Exact provider pause remains in JSON; this SQL column is only its representable mirror.
		Instant maximum = Instant.parse("9999-12-31T23:59:59.999999Z");
		if (value.isAfter(maximum)) {
			return LocalDateTime.ofInstant(maximum, ZoneOffset.UTC);
		}
		return LocalDateTime.ofInstant(value.plusNanos(999).truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
	}

	private <T> T transaction(boolean readOnly, Supplier<T> operation) {
		try {
			var transaction = new TransactionTemplate(transactions);
			transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
			transaction.setReadOnly(readOnly);
			transaction.setTimeout(2);
			return transaction.execute(status -> operation.get());
		} catch (RuntimeException ex) {
			throw new WeatherPersistenceFailure();
		}
	}
}
