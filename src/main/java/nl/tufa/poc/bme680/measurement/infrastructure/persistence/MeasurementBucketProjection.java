package nl.tufa.poc.bme680.measurement.infrastructure.persistence;

import java.math.BigDecimal;

/** At most 600 database aggregates, never a raw historical measurement stream. */
public interface MeasurementBucketProjection {
	long getBucketKey();
	long getSampleCount();
	String getFirstAt();
	String getLastAt();
	BigDecimal getTemperatureMin();
	BigDecimal getTemperatureMax();
	BigDecimal getTemperatureSum();
	BigDecimal getHumidityMin();
	BigDecimal getHumidityMax();
	BigDecimal getHumiditySum();
	BigDecimal getPressureMin();
	BigDecimal getPressureMax();
	BigDecimal getPressureSum();
	BigDecimal getGasMin();
	BigDecimal getGasMax();
	BigDecimal getGasSum();
	BigDecimal getBatteryMin();
	BigDecimal getBatteryMax();
	BigDecimal getBatterySum();
}
