package nl.tufa.poc.bme680.measurement.application;

import lombok.Getter;

/** Fixed safe message; adapters must not render causes or SQL diagnostics to users. */
@Getter
public class MeasurementReadException extends RuntimeException {
	private final Reason reason;

	public MeasurementReadException(Reason reason, Throwable cause) {
		super("Measurement reading is temporarily unavailable", cause);
		this.reason = reason;
	}

	public enum Reason {
		CAPACITY, INTERRUPTED, STORAGE
	}
}
