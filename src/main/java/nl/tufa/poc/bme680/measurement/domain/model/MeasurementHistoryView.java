package nl.tufa.poc.bme680.measurement.domain.model;

/** Chart and raw table belong to one bounded repeatable-read snapshot. */
public record MeasurementHistoryView(MeasurementSeries series, MeasurementHistoryPage history) { }
