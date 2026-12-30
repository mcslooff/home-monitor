package nl.tufa.poc.bme680.remeha.domain.model;

/** Typed, source-value-free diagnostics for validation AFTER successful HTTP/JSON decoding. */
public final class RemehaEnergyValidationFailure extends IllegalArgumentException {
	public enum Code { OUTCOME, ROW_LIMIT, MISSING_PERIOD_TIME, BEFORE_WINDOW, AFTER_WINDOW, DUPLICATE_PERIOD, OTHER_DOMAIN_VALUE }
	private final Code code;
	private final int index;
	private final long distanceSeconds;

	public RemehaEnergyValidationFailure(Code code, int index, long distanceSeconds) {
		super("Invalid Remeha energy: " + code);
		this.code = code;
		this.index = index;
		this.distanceSeconds = distanceSeconds;
	}

	public Code code() {
		return code;
	}

	public int index() {
		return index;
	}

	public long distanceSeconds() {
		return distanceSeconds;
	}
}
