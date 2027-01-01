package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import java.time.Duration;
import java.util.List;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import jakarta.persistence.EntityManager;
import nl.tufa.poc.bme680.measurement.application.MeasurementSourceNotFoundException;
import nl.tufa.poc.bme680.measurement.application.MeasurementAggregationLimitException;
import nl.tufa.poc.bme680.measurement.application.MeasurementWindowLimitException;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryCursor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryPage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSourcePage;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementHistoryView;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;
import nl.tufa.poc.bme680.measurement.domain.model.IaqReference;

@Repository
@RequiredArgsConstructor
public class JpaMeasurementReadRepositoryAdapter implements MeasurementReadRepository {
	private static final DateTimeFormatter SQL_UTC = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS", Locale.ROOT);
	private final SpringDataMeasurementRepository measurements;
	private final PlatformTransactionManager transactions;
	private final EntityManager entityManager;

	@Override
	public MeasurementSourcePage sources(String after) {
		return snapshot(() -> {
			var rows = measurements.latestSources(after == null ? "" : after, SOURCE_PAGE_SIZE + 1);
			var page = rows.stream().limit(SOURCE_PAGE_SIZE).map(MeasurementPersistenceMapper::toDomain).toList();
			return new MeasurementSourcePage(page, rows.size() > SOURCE_PAGE_SIZE ? page.getLast().deviceId() : null);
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
			checkedCount(window, MAX_WINDOW_SAMPLES);
			var rows = measurements.history(window.deviceId(), from, to,
					cursor == null ? null : lowerBound(cursor.after()), PAGE_SIZE + 1);
			var page = rows.stream().limit(PAGE_SIZE).map(MeasurementPersistenceMapper::toDomain).toList();
			var next = rows.size() > PAGE_SIZE
					? new MeasurementHistoryCursor(window, page.getLast().measuredAt()) : null;
			return new MeasurementHistoryPage(page, next);
		});
	}

	@Override
	public MeasurementSeries series(MeasurementWindow window, Duration gapThreshold) {
		return snapshot(() -> {
			long count = checkedCount(window, MAX_AGGREGATION_SAMPLES);
			if (count <= MeasurementBucketPeriod.MAX_POINTS) {
				var rows = measurements.history(window.deviceId(), lowerBound(window.from()), lowerBound(window.to()),
						null, MeasurementBucketPeriod.MAX_POINTS);
				return new MeasurementSeries(window, MeasurementBucketPeriod.RAW, gapThreshold,
						rows.stream().map(MeasurementPersistenceMapper::toDomain).toList(), List.of());
			}
			return new MeasurementAggregationReader(measurements).aggregate(window,
					MeasurementBucketPeriod.automatic(window), gapThreshold, count);
		});
	}

	@Override
	public MeasurementSeries periods(MeasurementWindow window, MeasurementBucketPeriod period, Duration gapThreshold) {
		period.spans(window);
		return snapshot(() -> {
			long count = checkedCount(window, MAX_AGGREGATION_SAMPLES);
			return new MeasurementAggregationReader(measurements).aggregate(window, period, gapThreshold, count);
		});
	}

	@Override
	public MeasurementHistoryView historyView(MeasurementWindow window, MeasurementHistoryCursor cursor, Duration gapThreshold) {
		return snapshot(() -> {
			long count = checkedCount(window, MAX_AGGREGATION_SAMPLES);
			MeasurementSeries series;
			List<Measurement> rows;
			if (count <= MeasurementBucketPeriod.MAX_POINTS) {
				var samples = count == 0 ? List.<Measurement>of() : measurements.history(window.deviceId(),
						lowerBound(window.from()), lowerBound(window.to()), null, MeasurementBucketPeriod.MAX_POINTS)
						.stream().map(MeasurementPersistenceMapper::toDomain).toList();
				series = new MeasurementSeries(window, MeasurementBucketPeriod.RAW, gapThreshold, samples, List.of());
				rows = samples.stream().filter(row -> cursor == null || row.measuredAt().isAfter(cursor.after()))
						.limit(PAGE_SIZE + 1).toList();
			} else {
				series = new MeasurementAggregationReader(measurements).chart(window,
						MeasurementBucketPeriod.automatic(window), gapThreshold, count);
				rows = measurements.history(window.deviceId(), lowerBound(window.from()), lowerBound(window.to()),
						cursor == null ? null : lowerBound(cursor.after()), PAGE_SIZE + 1)
						.stream().map(MeasurementPersistenceMapper::toDomain).toList();
			}
			var page = rows.stream().limit(PAGE_SIZE).toList();
			var next = rows.size() > PAGE_SIZE ? new MeasurementHistoryCursor(window, page.getLast().measuredAt()) : null;
			return new MeasurementHistoryView(series, new MeasurementHistoryPage(page, next));
		});
	}

	@Override
	public List<IaqReference.Hour> iaqHours(List<IaqReference.Window> windows) {
		return snapshot(() -> IaqReferenceQuery.read(entityManager, windows));
	}

	private long checkedCount(MeasurementWindow window, int maximumSamples) {
		long count = measurements.boundedSampleCount(window.deviceId(), lowerBound(window.from()), lowerBound(window.to()),
				maximumSamples + 1);
		if (count > maximumSamples) {
			if (maximumSamples == MAX_AGGREGATION_SAMPLES) {
				throw new MeasurementAggregationLimitException();
			}
			throw new MeasurementWindowLimitException();
		}
		if (count == 0 && measurements.latest(window.deviceId()).isEmpty()) {
			throw new MeasurementSourceNotFoundException();
		}
		return count;
	}

	/** Stored keys are whole seconds: ceil both bounds so subsecond filters retain exact membership. */
	static String lowerBound(Instant instant) {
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
