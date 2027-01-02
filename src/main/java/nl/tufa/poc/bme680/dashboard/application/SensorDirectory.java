package nl.tufa.poc.bme680.dashboard.application;

import java.util.List;

/** Navigation metadata only: registered devices and existing measurement sources. */
public interface SensorDirectory {
	List<Sensor> sensors();

	record Sensor(String deviceId, String label, boolean hasMeasurements) { }
}
