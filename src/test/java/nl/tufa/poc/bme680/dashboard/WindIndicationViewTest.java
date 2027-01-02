package nl.tufa.poc.bme680.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.dashboard.infrastructure.web.WindIndicationView;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue;
import nl.tufa.poc.bme680.weather.domain.model.WeatherValue.Status;

class WindIndicationViewTest {
	private static final List<String> COMPASS = List.of(
			"N", "NNO", "NO", "ONO", "O", "OZO", "ZO", "ZZO",
			"Z", "ZZW", "ZW", "WZW", "W", "WNW", "NW", "NNW");
	private static final BigDecimal EPSILON = new BigDecimal("0.000001");

	@Test
	void testAllDirectionCentresAndHalfOpenSectorBoundaries() {
		for (int index = 0; index < 16; index++) {
			var centre = index == 0 ? new BigDecimal("360") : new BigDecimal("22.5").multiply(BigDecimal.valueOf(index));
			assertEquals(COMPASS.get(index), WindIndicationView.direction(present(centre)).text());
			var boundary = new BigDecimal("11.25").add(new BigDecimal("22.5").multiply(BigDecimal.valueOf(index)));
			assertEquals(COMPASS.get(index), WindIndicationView.direction(present(boundary.subtract(EPSILON))).text());
			assertEquals(COMPASS.get((index + 1) % 16), WindIndicationView.direction(present(boundary)).text());
			assertEquals(COMPASS.get((index + 1) % 16), WindIndicationView.direction(present(boundary.add(EPSILON))).text());
		}
		assertEquals("N", WindIndicationView.direction(present(EPSILON)).text());
		assertEquals("Noordnoordwest", WindIndicationView.direction(present(new BigDecimal("337.5"))).meaning());
		assertEquals("N", WindIndicationView.direction(present(BigDecimal.ZERO)).text());
		assertEquals("Noord", WindIndicationView.direction(present(BigDecimal.ZERO)).meaning());
		assertNull(WindIndicationView.direction(present(EPSILON.negate())));
		assertNull(WindIndicationView.direction(present(new BigDecimal("360").add(EPSILON))));
	}

	@Test
	void testAllBeaufortLowerBoundsWithoutRoundingOrGaps() {
		var bounds = List.of("0.3", "1.6", "3.4", "5.5", "8.0", "10.8", "13.9", "17.2", "20.8", "24.5", "28.5", "32.7");
		for (int index = 0; index < bounds.size(); index++) {
			var boundary = new BigDecimal(bounds.get(index));
			assertEquals(index + " bft", WindIndicationView.beaufort(present(boundary.subtract(EPSILON))).text());
			assertEquals((index + 1) + " bft", WindIndicationView.beaufort(present(boundary)).text());
			assertEquals((index + 1) + " bft", WindIndicationView.beaufort(present(boundary.add(EPSILON))).text());
		}
		assertEquals("0 bft", WindIndicationView.beaufort(present(BigDecimal.ZERO)).text());
		assertEquals("Windkracht 0 Beaufort", WindIndicationView.beaufort(present(BigDecimal.ZERO)).meaning());
		assertEquals("12 bft", WindIndicationView.beaufort(present(new BigDecimal("100"))).text());
		assertNull(WindIndicationView.beaufort(present(EPSILON.negate())));
	}

	@Test
	void testMissingNullInvalidAndUnknownStatusNeverProduceAnIndication() {
		assertNull(WindIndicationView.direction(null));
		assertNull(WindIndicationView.beaufort(null));
		for (var status : Status.values()) {
			var absent = new WeatherValue(null, status);
			assertNull(WindIndicationView.direction(absent));
			assertNull(WindIndicationView.beaufort(absent));
			if (status != Status.PRESENT) {
				var unusable = new WeatherValue(new BigDecimal("90"), status);
				assertNull(WindIndicationView.direction(unusable));
				assertNull(WindIndicationView.beaufort(unusable));
			}
		}
	}

	private WeatherValue present(BigDecimal number) {
		return new WeatherValue(number, Status.PRESENT);
	}
}
