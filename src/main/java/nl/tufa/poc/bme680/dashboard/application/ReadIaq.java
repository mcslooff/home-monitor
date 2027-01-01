package nl.tufa.poc.bme680.dashboard.application;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.measurement.application.ReadMeasurements;
import nl.tufa.poc.bme680.measurement.domain.model.IndicativeIaq;
import nl.tufa.poc.bme680.measurement.domain.model.IaqReference;
import nl.tufa.poc.bme680.measurement.domain.model.Measurement;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementReadRepository;

/** Cache references only, never current measurements/scores. A cold batch has one non-queuing flight. */
@RequiredArgsConstructor
public final class ReadIaq {
	private static final System.Logger LOG = System.getLogger(ReadIaq.class.getName());
	private static final int CAPACITY = 1000;
	private static final Duration TTL = Duration.ofMinutes(15);
	private final ReadMeasurements measurements;
	private final Map<IaqReference.Window, Entry> cache = new LinkedHashMap<>(128, 0.75f, true);
	private final ReentrantLock flight = new ReentrantLock();

	public Map<String, IndicativeIaq.Value> read(List<Measurement> rows, Instant now) {
		if (rows.size() > MeasurementReadRepository.SOURCE_PAGE_SIZE) throw new IllegalArgumentException("IAQ page exceeds visible sensor budget");
		var references = new HashMap<IaqReference.Window, Entry>();
		var missing = new ArrayList<IaqReference.Window>();
		for (var row : rows) {
			if (IndicativeIaq.currentStatus(row.calculated(), row.measuredAt().isAfter(now)) != IndicativeIaq.Status.AVAILABLE) continue;
			var key = window(row);
			Entry entry = cached(key, now);
			if (entry == null) missing.add(key);
			else references.put(key, entry);
		}
		if (!missing.isEmpty() && flight.tryLock()) {
			try {
				missing.removeIf(key -> {
					var existing = cached(key, now);
					if (existing == null) return false;
					references.put(key, existing);
					return true;
				});
				if (!missing.isEmpty()) load(missing, now, references);
			} finally {
				flight.unlock();
			}
		}
		var result = new HashMap<String, IndicativeIaq.Value>();
		for (var row : rows) {
			Entry entry = references.get(window(row));
			boolean failed = entry == null || entry.failed();
			result.put(row.deviceId(), IndicativeIaq.evaluate(row.calculated(), row.measuredAt().isAfter(now),
					entry == null ? null : entry.reference(), failed));
		}
		return Map.copyOf(result);
	}

	private void load(List<IaqReference.Window> windows, Instant now, Map<IaqReference.Window, Entry> references) {
		try {
			var hours = measurements.iaqHours(windows);
			if (hours.size() > windows.size() * IaqReference.HOURS
					|| hours.stream().anyMatch(hour -> windows.stream().noneMatch(key -> key.deviceId().equals(hour.deviceId())))) {
				throw new IllegalStateException("IAQ reference batch has unexpected sources/results");
			}
			var byDevice = hours.stream().collect(java.util.stream.Collectors.groupingBy(IaqReference.Hour::deviceId));
			var entries = new HashMap<IaqReference.Window, Entry>();
			for (var key : windows) {
				entries.put(key, new Entry(IaqReference.from(key, byDevice.getOrDefault(key.deviceId(), List.of()), now),
						now.plus(TTL), false));
			}
			entries.forEach((key, entry) -> {
				put(key, entry);
				references.put(key, entry);
			});
		} catch (RuntimeException failure) {
			LOG.log(System.Logger.Level.WARNING, "IAQ reference batch unavailable; sources=" + windows.size(), failure);
			for (var key : windows) {
				var entry = new Entry(null, now.plus(TTL), true);
				put(key, entry);
				references.put(key, entry);
			}
		}
	}

	private synchronized Entry cached(IaqReference.Window key, Instant now) {
		var entry = cache.get(key);
		if (entry != null && !now.isBefore(entry.expiresAt())) {
			cache.remove(key);
			return null;
		}
		return entry;
	}

	private synchronized void put(IaqReference.Window key, Entry entry) {
		cache.put(key, entry);
		while (cache.size() > CAPACITY) cache.remove(cache.keySet().iterator().next());
	}

	synchronized int cachedReferences() { return cache.size(); }

	private static IaqReference.Window window(Measurement row) {
		return new IaqReference.Window(row.deviceId(), row.measuredAt().truncatedTo(ChronoUnit.HOURS),
				IndicativeIaq.COMPENSATION_VERSION, IndicativeIaq.MODEL_VERSION);
	}

	private record Entry(IaqReference reference, Instant expiresAt, boolean failed) { }
}
