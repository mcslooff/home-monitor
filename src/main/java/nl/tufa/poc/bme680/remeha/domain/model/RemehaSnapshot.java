package nl.tufa.poc.bme680.remeha.domain.model;

import java.util.HashSet;
import java.util.Objects;

/** One complete successful collection, not a device measurement or a claim of current health. */
public record RemehaSnapshot(String sourceId, RemehaDashboard dashboard) {
	public RemehaSnapshot {
		requireSourceId(sourceId);
		Objects.requireNonNull(dashboard);
		if (dashboard.appliances().size() > 32) {
			throw new IllegalArgumentException("Too many Remeha appliances");
		}
		var ids = new HashSet<String>();
		for (var appliance : dashboard.appliances()) {
			requireId(appliance.applianceId());
			if (!ids.add(appliance.applianceId())) {
				throw new IllegalArgumentException("Duplicate Remeha appliance");
			}
			var zones = new HashSet<String>();
			if (appliance.climateZones().presence() == RemehaField.Presence.PRESENT) {
				if (appliance.climateZones().value().size() > 32) {
					throw new IllegalArgumentException("Too many Remeha climate zones");
				}
				for (var zone : appliance.climateZones().value()) {
					requireId(zone.climateZoneId());
					if (!appliance.applianceId().equals(zone.applianceId()) || !zones.add(zone.climateZoneId())) {
						throw new IllegalArgumentException("Invalid Remeha climate zone identity");
					}
				}
			}
			zones.clear();
			if (appliance.hotWaterZones().presence() == RemehaField.Presence.PRESENT) {
				if (appliance.hotWaterZones().value().size() > 32) {
					throw new IllegalArgumentException("Too many Remeha hot-water zones");
				}
				for (var zone : appliance.hotWaterZones().value()) {
					requireId(zone.hotWaterZoneId());
					if (!appliance.applianceId().equals(zone.applianceId()) || !zones.add(zone.hotWaterZoneId())) {
						throw new IllegalArgumentException("Invalid Remeha hot-water zone identity");
					}
				}
			}
		}
	}

	public static void requireSourceId(String sourceId) {
		if (sourceId == null || !sourceId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
			throw new IllegalArgumentException("Invalid Remeha source identity");
		}
	}

	private static void requireId(String id) {
		if (id == null || id.isBlank() || id.length() > 128) {
			throw new IllegalArgumentException("Invalid Remeha entity identity");
		}
	}
}
