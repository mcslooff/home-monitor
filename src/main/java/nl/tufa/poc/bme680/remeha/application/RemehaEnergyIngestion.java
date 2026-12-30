package nl.tufa.poc.bme680.remeha.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;

/** Shares the dashboard's admission: no scheduler, token acquisition or independent provider retry here. */
@RequiredArgsConstructor
public final class RemehaEnergyIngestion {
	private final RemehaEnergyRepository repository;
	private final RemehaEnergyClient client;

	public Optional<RemehaEnergyRequest> plan(String source, RemehaDashboard dashboard, Instant now) {
		var capable = dashboard.appliances().stream()
				.filter(a -> RemehaField.present(true).equals(a.capabilities().get("capabilityEnergyConsumption")))
				.map(RemehaDashboard.Appliance::applianceId).sorted().toList();
		if (capable.isEmpty()) {
			return Optional.empty();
		}
		var existing = new HashMap<Key, Instant>();
		repository.schedules(source, capable).forEach(s -> existing.put(new Key(s.applianceId(), s.granularity()), s.nextAttemptAt()));
		var due = new ArrayList<RemehaEnergyRepository.Schedule>();
		for (var appliance : capable) {
			for (var granularity : Granularity.values()) {
				var next = existing.getOrDefault(new Key(appliance, granularity), Instant.EPOCH);
				if (!now.isBefore(next)) {
					due.add(new RemehaEnergyRepository.Schedule(appliance, granularity, next));
				}
			}
		}
		// Oldest due first, including newly discovered keys. Never catch up unbounded history after restart.
		return due.stream().min(Comparator.comparing(RemehaEnergyRepository.Schedule::nextAttemptAt)
				.thenComparing(RemehaEnergyRepository.Schedule::applianceId)
				.thenComparing(RemehaEnergyRepository.Schedule::granularity))
				.map(s -> RemehaEnergyRequest.recent(source, s.applianceId(), s.granularity(), now));
	}

	public RemehaEnergyAttempt fetch(String token, RemehaEnergyRequest request, Instant collectedAt) {
		try {
			return new RemehaEnergyAttempt(request, collectedAt, client.energy(token, request), null, null);
		} catch (RemehaCollectionFailure failure) {
			return new RemehaEnergyAttempt(request, collectedAt, null, failure.reason(), failure.retryAt());
		} catch (IllegalArgumentException failure) {
			return new RemehaEnergyAttempt(request, collectedAt, null, Reason.RESPONSE, null);
		}
	}

	private record Key(String appliance, Granularity granularity) { }
}
