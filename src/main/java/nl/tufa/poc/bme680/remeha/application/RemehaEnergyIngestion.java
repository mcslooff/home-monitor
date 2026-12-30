package nl.tufa.poc.bme680.remeha.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Optional;
import java.util.function.Supplier;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaCollectionSettings;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyAttempt;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyValidationFailure;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaField;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionEvents;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyClient;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaEnergyRepository;

/** Shares the dashboard's admission: no scheduler, token acquisition or independent provider retry here. */
@RequiredArgsConstructor
public final class RemehaEnergyIngestion {
	private final RemehaEnergyRepository repository;
	private final RemehaEnergyClient client;
	private final RemehaCollectionEvents events;
	private final Supplier<RemehaCollectionSettings> settings;

	public RemehaEnergyIngestion(RemehaEnergyRepository repository, RemehaEnergyClient client) {
		this(repository, client, RemehaCollectionEvents.NONE);
	}

	public RemehaEnergyIngestion(RemehaEnergyRepository repository, RemehaEnergyClient client, RemehaCollectionEvents events) {
		this(repository, client, events, RemehaCollectionSettings::defaults);
	}

	public Optional<RemehaEnergyRequest> plan(String source, RemehaDashboard dashboard, Instant now) {
		var capable = dashboard.appliances().stream()
				.filter(a -> RemehaField.present(true).equals(a.capabilities().get("capabilityEnergyConsumption")))
				.map(RemehaDashboard.Appliance::applianceId).sorted().toList();
		if (capable.isEmpty()) {
			return Optional.empty();
		}
		var policy = settings.get();
		var existing = new HashMap<Key, RemehaEnergyRepository.Schedule>();
		repository.schedules(source, capable).forEach(s -> existing.put(new Key(s.applianceId(), s.granularity()), s));
		var due = new ArrayList<RemehaEnergyRepository.Schedule>();
		for (var appliance : capable) {
			for (var granularity : Granularity.values()) {
				var previous = existing.get(new Key(appliance, granularity));
				var next = previous == null ? Instant.EPOCH : previous.nextAttemptAt();
				if (previous != null && previous.successful() && previous.collectedAt() != null) {
					boolean backlog = previous.finalizedUntil() == null
							|| previous.finalizedUntil().isBefore(policy.bucketStart(granularity, policy.effectiveNow(now)));
					next = previous.collectedAt().plus(backlog ? java.time.Duration.ofMinutes(policy.dashboardMinutes())
							: policy.interval(granularity));
				}
				if (!now.isBefore(next)) {
					due.add(new RemehaEnergyRepository.Schedule(appliance, granularity, next, null,
							previous == null ? null : previous.finalizedUntil(), false));
				}
			}
		}
		// Oldest due first, including newly discovered keys. Never catch up unbounded history after restart.
		return due.stream().sorted(Comparator.comparing(RemehaEnergyRepository.Schedule::nextAttemptAt)
				.thenComparing(RemehaEnergyRepository.Schedule::applianceId)
				.thenComparing(RemehaEnergyRepository.Schedule::granularity))
				.map(s -> policy.request(source, s.applianceId(), s.granularity(), s.finalizedUntil(), now))
				.flatMap(Optional::stream).findFirst();
	}

	public RemehaEnergyAttempt fetch(String token, RemehaEnergyRequest request, Instant collectedAt) {
		RemehaEnergyResponse response = null;
		try {
			response = client.energy(token, request);
			return new RemehaEnergyAttempt(request, collectedAt, response, null, null);
		} catch (RemehaCollectionFailure failure) {
			return new RemehaEnergyAttempt(request, collectedAt, null, failure.reason(), failure.retryAt());
		} catch (IllegalArgumentException failure) {
			var code = failure instanceof RemehaEnergyValidationFailure safe ? safe.code()
					: RemehaEnergyValidationFailure.Code.OTHER_DOMAIN_VALUE;
			int index = failure instanceof RemehaEnergyValidationFailure safe ? safe.index() : -1;
			long distance = failure instanceof RemehaEnergyValidationFailure safe ? safe.distanceSeconds() : 0;
			events.energyValidation(request.granularity(), request.from(), request.to(), request.validationUpperExclusive(),
					response == null ? -1 : response.data().size(),
					code, index, distance);
			return new RemehaEnergyAttempt(request, collectedAt, null, Reason.RESPONSE, null);
		}
	}

	private record Key(String appliance, Granularity granularity) { }
}
