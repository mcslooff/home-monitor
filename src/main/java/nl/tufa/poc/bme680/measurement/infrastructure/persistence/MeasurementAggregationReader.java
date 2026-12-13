package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucket;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementBucketPeriod;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementMetric;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementSeries;
import nl.tufa.poc.bme680.measurement.domain.model.MeasurementWindow;
import nl.tufa.poc.bme680.measurement.domain.model.SampleStatistics;

/** Called only inside the read adapter's budget-checked repeatable-read transaction. */
@RequiredArgsConstructor
final class MeasurementAggregationReader {
	private static final DateTimeFormatter SQL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
	private final SpringDataMeasurementRepository measurements;

	MeasurementSeries aggregate(MeasurementWindow window, MeasurementBucketPeriod period, Duration gap, long sampleCount) {
		return aggregate(window, period, gap, sampleCount, false);
	}

	MeasurementSeries chart(MeasurementWindow window, MeasurementBucketPeriod period, Duration gap, long sampleCount) {
		return aggregate(window, period, gap, sampleCount, true);
	}

	private MeasurementSeries aggregate(MeasurementWindow window, MeasurementBucketPeriod period, Duration gap,
			long sampleCount, boolean combined) {
		var spans = period.spans(window);
		var rules = MeasurementBucketPeriod.DISPLAY_ZONE.getRules();
		var offsets = new int[4];
		var cuts = new String[3];
		int offset = rules.getOffset(window.from()).getTotalSeconds();
		var transition = rules.nextTransition(window.from());
		for (int index = 0; index < offsets.length; index++) {
			offsets[index] = offset;
			if (index < cuts.length) {
				cuts[index] = JpaMeasurementReadRepositoryAdapter.lowerBound(window.to());
				if (transition != null && transition.getInstant().isBefore(window.to())) {
					cuts[index] = JpaMeasurementReadRepositoryAdapter.lowerBound(transition.getInstant());
					offset = transition.getOffsetAfter().getTotalSeconds();
					transition = rules.nextTransition(transition.getInstant());
				}
			}
		}
		if (transition != null && transition.getInstant().isBefore(window.to())) {
			throw new IllegalStateException("Unsupported number of timezone transitions");
		}
		var gapKeys = new HashSet<Long>();
		List<? extends MeasurementBucketProjection> projections;
		if (sampleCount == 0) {
			projections = List.of();
		} else if (combined) {
			var chart = measurements.chartStatistics(window.deviceId(),
					JpaMeasurementReadRepositoryAdapter.lowerBound(window.from()),
					JpaMeasurementReadRepositoryAdapter.lowerBound(window.to()), period.getSeconds(), period.getCalendarCode(),
					cuts[0], cuts[1], cuts[2], offsets[0], offsets[1], offsets[2], offsets[3], gap.getSeconds());
			projections = chart;
			chart.stream().filter(row -> row.getGapWithin() != 0).forEach(row -> gapKeys.add(row.getBucketKey()));
		} else {
			projections = measurements.aggregate(window.deviceId(),
					JpaMeasurementReadRepositoryAdapter.lowerBound(window.from()),
					JpaMeasurementReadRepositoryAdapter.lowerBound(window.to()), period.getSeconds(), period.getCalendarCode(),
					cuts[0], cuts[1], cuts[2], offsets[0], offsets[1], offsets[2], offsets[3]);
		}
		var rows = new HashMap<Long, MeasurementBucketProjection>();
		for (var row : projections) {
			if (rows.put(row.getBucketKey(), row) != null) {
				throw new IllegalStateException("Duplicate aggregate bucket");
			}
		}
		if (!combined && projections.stream().anyMatch(row -> row.getSampleCount() > 1)) {
			var gaps = measurements.gaps(window.deviceId(),
					JpaMeasurementReadRepositoryAdapter.lowerBound(window.from()),
					JpaMeasurementReadRepositoryAdapter.lowerBound(window.to()), period.getSeconds(), period.getCalendarCode(),
					cuts[0], cuts[1], cuts[2], offsets[0], offsets[1], offsets[2], offsets[3], gap.getSeconds());
			if (gaps.size() != projections.size()) {
				throw new IllegalStateException("Gap keys do not match statistics");
			}
			for (var row : gaps) {
				if (!rows.containsKey(row.getBucketKey())) {
					throw new IllegalStateException("Unexpected gap bucket");
				}
				if (row.getGapWithin() != 0) {
					gapKeys.add(row.getBucketKey());
				}
			}
		}
		var buckets = new ArrayList<MeasurementBucket>();
		MeasurementBucket previous = null;
		for (var span : spans) {
			var row = rows.remove(span.key());
			long count = row == null ? 0 : row.getSampleCount();
			var first = row == null ? null : utc(row.getFirstAt());
			var last = row == null ? null : utc(row.getLastAt());
			boolean gapBefore = previous != null && (previous.last() == null || first == null
					|| Duration.between(previous.last(), first).compareTo(gap) > 0);
			var bucket = new MeasurementBucket(span, count, statistics(row), first, last,
					gapKeys.contains(span.key()), gapBefore);
			buckets.add(bucket);
			previous = bucket;
		}
		if (!rows.isEmpty() || projections.size() > MeasurementBucketPeriod.MAX_POINTS) {
			throw new IllegalStateException("Aggregate keys do not match the planned buckets");
		}
		return new MeasurementSeries(window, period, gap, List.of(), buckets);
	}

	private static Instant utc(String value) {
		return LocalDateTime.parse(Objects.requireNonNull(value), SQL_TIME).toInstant(ZoneOffset.UTC);
	}

	private static Map<MeasurementMetric, SampleStatistics> statistics(MeasurementBucketProjection row) {
		if (row == null) {
			var result = new HashMap<MeasurementMetric, SampleStatistics>();
			for (var metric : MeasurementMetric.values()) {
				result.put(metric, SampleStatistics.empty());
			}
			return result;
		}
		long count = row.getSampleCount();
		return Map.of(
				MeasurementMetric.TEMPERATURE,
				new SampleStatistics(count, row.getTemperatureMin(), row.getTemperatureMax(), row.getTemperatureSum()),
				MeasurementMetric.HUMIDITY,
				new SampleStatistics(count, row.getHumidityMin(), row.getHumidityMax(), row.getHumiditySum()),
				MeasurementMetric.AIR_PRESSURE,
				new SampleStatistics(count, row.getPressureMin(), row.getPressureMax(), row.getPressureSum()),
				MeasurementMetric.GAS_RESISTANCE,
				new SampleStatistics(count, row.getGasMin(), row.getGasMax(), row.getGasSum()),
				MeasurementMetric.BATTERY_VOLTAGE,
				new SampleStatistics(count, row.getBatteryMin(), row.getBatteryMax(), row.getBatterySum()));
	}
}
