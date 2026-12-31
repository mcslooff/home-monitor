package nl.tufa.poc.bme680.remeha.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard.Appliance;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingKey;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaReadingMetric;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshot;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotPage;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaOverviewWindow;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaSnapshotOverview;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionSettingsStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionStore;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaSnapshotRepository;

/** Storage-only presentation. No authenticator, vault, collector or provider client is reachable through this use case. */
@RequiredArgsConstructor
public final class ReadRemeha {
	public static final int HISTORY_MAXIMUM_DAYS = 31;
	private final RemehaCollectionStore collection;
	private final RemehaCollectionSettingsStore settings;
	private final RemehaSnapshotRepository snapshots;
	private final RemehaEnergyRepository energy;
	private final Clock clock;
	private final boolean processAvailable;

	public record Current(RemehaCollectionStore.Status status, RemehaSnapshot snapshot, Instant renderedAt,
			Duration staleAfter, boolean processAvailable) { }
	public record History(Current current, String key, RemehaReadingMetric metric, String zoneKey,
			Instant from, Instant to, RemehaSnapshotPage page, RemehaSnapshotOverview overview) { }
	public record Energy(Current current, String key, Granularity granularity, Instant from, Instant to,
			List<RemehaEnergyRepository.Stored> periods, RemehaEnergyRepository.PollStatus status, Instant nextAfter) {
		public Energy { periods = List.copyOf(periods); }
	}
	public static final class NotFound extends RuntimeException {
		public NotFound() { super("Remeha appliance not present in the latest snapshot"); }
	}

	public Current current() {
		var status = collection.status();
		var policy = settings.current();
		var latest = snapshots.latest(status.sourceId()).orElse(null);
		return new Current(status, latest, clock.instant(), Duration.ofMinutes(Math.max(30, 3L * policy.dashboardMinutes())),
				processAvailable);
	}

	public Optional<Appliance> appliance(Current current, String key) {
		var id = RemehaReadingKey.identity(key);
		return current.snapshot() == null ? Optional.empty()
				: current.snapshot().dashboard().appliances().stream().filter(a -> a.applianceId().equals(id)).findFirst();
	}

	public History history(String key, String metricName, String zoneKey, String from, String to, String range, String before) {
		return history(current(), key, metricName, zoneKey, from, to, range, before);
	}

	public History history(Current current, String key, String metricName, String zoneKey,
			String from, String to, String range, String before) {
		RemehaReadingKey.identity(key);
		zoneKey = zoneKey == null || zoneKey.isEmpty() ? null : zoneKey;
		var metric = metricName == null ? RemehaReadingMetric.WATER_PRESSURE : RemehaReadingMetric.valueOf(metricName);
		if (metric.scope() == RemehaReadingMetric.Scope.APPLIANCE) {
			if (zoneKey != null && !zoneKey.isEmpty()) {
				throw new IllegalArgumentException("A zone is not valid for this metric");
			}
		} else {
			RemehaReadingKey.identity(zoneKey);
		}
		var window = window(from, to, range, 1, HISTORY_MAXIMUM_DAYS);
		var cursor = before == null ? null : boundary(before);
		var page = snapshots.history(new RemehaSnapshotWindow(current.status().sourceId(), window[0], window[1], cursor, 20));
		var overview = snapshots.overview(new RemehaOverviewWindow(current.status().sourceId(), window[0], window[1]));
		return new History(current, key, metric, zoneKey, window[0], window[1], page, overview);
	}

	public Energy energy(String key, String granularityName, String from, String to, String after) {
		return energy(current(), key, granularityName, from, to, after);
	}

	public Energy energy(Current current, String key, String granularityName, String from, String to, String after) {
		String id = RemehaReadingKey.identity(key);
		var granularity = granularityName == null ? Granularity.DAILY : Granularity.valueOf(granularityName);
		var window = window(from, to, null, energyDefaultDays(granularity), energyMaximumDays(granularity));
		Instant lower = window[0];
		if (after != null) {
			var cursor = boundary(after);
			if (cursor.isBefore(lower) || !cursor.isBefore(window[1])) {
				throw new IllegalArgumentException("Invalid energy continuation");
			}
			lower = cursor.plusNanos(1);
		}
		var request = new RemehaEnergyRequest(current.status().sourceId(), id, granularity, lower, window[1]);
		var periods = energy.periods(request, 64);
		var status = energy.status(request.sourceId(), id, granularity).orElse(null);
		var last = periods.isEmpty() ? null : periods.getLast().sample().period().timeStamp().instant();
		return new Energy(current, key, granularity, window[0], window[1], periods, status,
				periods.size() == 64 && last.plusNanos(1).isBefore(window[1]) ? last : null);
	}

	public static int energyDefaultDays(Granularity granularity) {
		return switch (granularity) {
			case DAILY -> 3;
			case MONTHLY -> 180;
			case YEARLY -> 730;
		};
	}

	public static int energyMaximumDays(Granularity granularity) {
		return switch (granularity) {
			case DAILY -> 7;
			case MONTHLY -> 370;
			case YEARLY -> 1100;
		};
	}

	private Instant[] window(String from, String to, String range, int defaultDays, int maximumDays) {
		Instant start;
		Instant end;
		if (from != null || to != null) {
			if (range != null) {
				throw new IllegalArgumentException("Choose explicit boundaries or a preset");
			}
			start = boundary(from);
			end = boundary(to);
		} else {
			int days = switch (range == null ? "" : range) {
				case "" -> defaultDays;
				case "24h" -> 1;
				case "7d" -> 7;
				case "31d" -> 31;
				default -> throw new IllegalArgumentException("Invalid Remeha history preset");
			};
			end = clock.instant().truncatedTo(ChronoUnit.SECONDS);
			start = end.minus(Duration.ofDays(days));
		}
		if (!start.isBefore(end) || Duration.between(start, end).compareTo(Duration.ofDays(maximumDays)) > 0) {
			throw new IllegalArgumentException("Invalid bounded Remeha reading window");
		}
		return new Instant[] {start, end};
	}

	private Instant boundary(String value) {
		if (value == null || value.length() > 64 || value.isBlank()) {
			throw new IllegalArgumentException("Invalid Remeha history boundary");
		}
		var instant = OffsetDateTime.parse(value).toInstant();
		if (instant.isBefore(Instant.parse("1000-01-01T00:00:00Z"))
				|| instant.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
			throw new IllegalArgumentException("Invalid Remeha history boundary");
		}
		return instant;
	}
}
