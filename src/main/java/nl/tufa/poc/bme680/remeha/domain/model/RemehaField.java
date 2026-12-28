package nl.tufa.poc.bme680.remeha.domain.model;

import java.util.Objects;

/** JSON absence is not an explicit null, false, zero or an empty collection. */
public record RemehaField<T>(Presence presence, T value) {
	public enum Presence { MISSING, NULL, PRESENT }

	public RemehaField {
		Objects.requireNonNull(presence);
		if ((presence == Presence.PRESENT) != (value != null)) {
			throw new IllegalArgumentException("Invalid Remeha field state");
		}
	}

	public static <T> RemehaField<T> missing() {
		return new RemehaField<>(Presence.MISSING, null);
	}

	public static <T> RemehaField<T> nullValue() {
		return new RemehaField<>(Presence.NULL, null);
	}

	public static <T> RemehaField<T> present(T value) {
		return new RemehaField<>(Presence.PRESENT, Objects.requireNonNull(value));
	}
}
