package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.application.MeasurementSourceNotFoundException;
import nl.tufa.poc.bme680.measurement.application.MeasurementWindowLimitException;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryPage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;

@Repository
@RequiredArgsConstructor
public class JpaMeasurementReadRepositoryAdapter implements MeasurementReadRepository {
	private static final DateTimeFormatter SQL_UTC = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS", Locale.ROOT);
	private final SpringDataMeasurementRepository measurements;
	private final PlatformTransactionManager transactions;

	@Override
	public MeasurementSourcePage sources(String after) {
		return snapshot(() -> {
			var rows = measurements.latestSources(after == null ? "" : after, PAGE_SIZE + 1);
			var page = rows.stream().limit(PAGE_SIZE).map(MeasurementPersistenceMapper::toDomain).toList();
			return new MeasurementSourcePage(page, rows.size() > PAGE_SIZE ? page.getLast().deviceId() : null);
		});
	}

	@Override
	public Optional<Measurement> latest(String deviceId) {
		return snapshot(() -> measurements.latest(deviceId).map(MeasurementPersistenceMapper::toDomain));
	}

	@Override
	public MeasurementHistoryPage history(MeasurementWindow window, MeasurementHistoryCursor cursor) {
		return snapshot(() -> {
			var from = lowerBound(window.from());
			var to = lowerBound(window.to());
			long count = measurements.boundedSampleCount(window.deviceId(), from, to, MAX_WINDOW_SAMPLES + 1);
			if (count > MAX_WINDOW_SAMPLES) {
				throw new MeasurementWindowLimitException();
			}
			if (count == 0 && measurements.latest(window.deviceId()).isEmpty()) {
				throw new MeasurementSourceNotFoundException();
			}
			var rows = measurements.history(window.deviceId(), from, to,
					cursor == null ? null : lowerBound(cursor.after()), PAGE_SIZE + 1);
			var page = rows.stream().limit(PAGE_SIZE).map(MeasurementPersistenceMapper::toDomain).toList();
			var next = rows.size() > PAGE_SIZE
					? new MeasurementHistoryCursor(window, page.getLast().measuredAt()) : null;
			return new MeasurementHistoryPage(page, next);
		});
	}

	/** Stored keys are whole seconds: ceil both bounds so subsecond filters retain exact membership. */
	private static String lowerBound(Instant instant) {
		var ceiling = instant.getNano() == 0 ? instant : Instant.ofEpochSecond(instant.getEpochSecond() + 1);
		// Exclusive ceiling above the last stored second still includes that final key.
		if (ceiling.equals(Instant.ofEpochSecond(253402300800L))) {
			return SQL_UTC.format(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000));
		}
		// Native LocalDateTime parameters otherwise inherit Hibernate's JDBC timezone.
		// Bind a canonical UTC string (not SQL interpolation) against the UTC DATETIME column.
		return SQL_UTC.format(LocalDateTime.ofInstant(ceiling, ZoneOffset.UTC));
	}

	private <T> T snapshot(Supplier<T> operation) {
		var transaction = new TransactionTemplate(transactions);
		transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		transaction.setReadOnly(true);
		transaction.setTimeout(2);
		return transaction.execute(status -> operation.get());
	}
}
