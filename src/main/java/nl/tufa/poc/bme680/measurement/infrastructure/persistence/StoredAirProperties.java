package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import nl.tufa.poc.bme680.measurement.domain.model.AirProperties;

@Embeddable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class StoredAirProperties {
	@Column(name = "wet_bulb_temperature", precision = 20, scale = 6)
	private BigDecimal wetBulb;
	@Column(name = "dew_point_temperature", precision = 20, scale = 6)
	private BigDecimal dewPoint;
	@Column(name = "moist_air_enthalpy", precision = 20, scale = 6)
	private BigDecimal enthalpy;
	@Column(name = "absolute_humidity", precision = 20, scale = 6)
	private BigDecimal absoluteHumidity;
	@Column(name = "vapor_pressure_deficit", precision = 20, scale = 6)
	private BigDecimal vaporPressureDeficit;
	@Column(precision = 20, scale = 6)
	private BigDecimal humidex;
	@Column(name = "wbgt_shade", precision = 20, scale = 6)
	private BigDecimal wbgtShade;
	@Column(name = "degree_of_saturation", precision = 20, scale = 6)
	private BigDecimal saturationDegree;
	@Column(name = "compensated_gas_resistance", precision = 24, scale = 6)
	private BigDecimal compensatedGasResistance;
	@Column(name = "calculation_version")
	private Integer version;

	static StoredAirProperties from(AirProperties value) {
		return new StoredAirProperties(value.wetBulb(), value.dewPoint(), value.enthalpy(), value.absoluteHumidity(),
				value.vaporPressureDeficit(), value.humidex(), value.wbgtShade(), value.saturationDegree(),
				value.compensatedGasResistance(), value.version());
	}

	public AirProperties toDomain() {
		return new AirProperties(wetBulb, dewPoint, enthalpy, absoluteHumidity, vaporPressureDeficit, humidex,
				wbgtShade, saturationDegree, compensatedGasResistance, version);
	}
}
