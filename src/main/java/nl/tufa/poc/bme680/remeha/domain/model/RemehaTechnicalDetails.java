package nl.tufa.poc.bme680.remeha.domain.model;

import java.util.List;

/** Only metadata consumed by the upstream coordinator is established; no full schema is claimed. */
public record RemehaTechnicalDetails(RemehaField<String> applianceName,
		RemehaField<List<Gateway>> internetConnectedGateways) {
	public RemehaTechnicalDetails {
		if (internetConnectedGateways.presence() == RemehaField.Presence.PRESENT) {
			internetConnectedGateways = RemehaField.present(List.copyOf(internetConnectedGateways.value()));
		}
	}

	public record Gateway(RemehaField<String> name, RemehaField<String> hardwareVersion,
			RemehaField<String> softwareVersion) { }
}
