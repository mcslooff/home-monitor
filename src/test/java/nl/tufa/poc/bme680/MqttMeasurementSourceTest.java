package nl.tufa.poc.bme680;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.controller.dto.MeasurementDto;
import nl.tufa.poc.bme680.controller.dto.PowerDto;
import nl.tufa.poc.bme680.controller.dto.StationDto;
import nl.tufa.poc.bme680.routes.MqttMeasurementSource;

class MqttMeasurementSourceTest {
	@Test
	void testTopicSuppliesStationIdentityWhileMeasurementAndOriginalDtoStayUnchanged() {
		var station = new StationDto("legacyLabel", "DisplayLabel", "1.0.0", new PowerDto());
		var dto = new Bme680MeasurementDto(123L, station, new MeasurementDto());
		var bound = MqttMeasurementSource.bind("sensors/living-room/measur", "sensors/living-room/measur", dto);
		assertEquals("living-room", bound.getStation().getId());
		assertEquals("living-room", bound.getStation().getName());
		assertEquals("1.0.0", bound.getStation().getVersion());
		assertSame(dto.getMeasurement(), bound.getMeasurement());
		assertSame(station.getPower(), bound.getStation().getPower());
		assertEquals(dto.getTimestamp(), bound.getTimestamp());
		assertEquals("legacyLabel", dto.getStation().getId());
		assertEquals("DisplayLabel", dto.getStation().getName());
	}

	@Test
	void testConfiguredTopicsAreConcreteDistinctAndOrdered() {
		assertEquals(List.of("sensors/roomA/measur", "sensors/roomB/measur"),
				MqttMeasurementSource.topics(" sensors/roomA/measur , sensors/roomB/measur "));
		assertThrows(IllegalArgumentException.class, () -> MqttMeasurementSource.topics(""));
		assertThrows(IllegalArgumentException.class, () -> MqttMeasurementSource.topics("measurements"));
		assertThrows(IllegalArgumentException.class,
				() -> MqttMeasurementSource.topics("sensors/roomA/measur,sensors/roomA/measur"));
	}

	@Test
	void testEnabledRoutesRequireCompleteCredentialConfiguration() {
		MqttMeasurementSource.requireCredentials(false, "", "", "");
		MqttMeasurementSource.requireCredentials(true, "backend", "configured-secret", "backend:v2");
		assertThrows(IllegalArgumentException.class,
				() -> MqttMeasurementSource.requireCredentials(true, "backend", "", "backend:v2"));
		assertThrows(IllegalArgumentException.class,
				() -> MqttMeasurementSource.requireCredentials(true, "", "", ""));
		assertThrows(IllegalArgumentException.class,
				() -> MqttMeasurementSource.requireCredentials(true, "backend", "configured-secret", ""));
	}
}
