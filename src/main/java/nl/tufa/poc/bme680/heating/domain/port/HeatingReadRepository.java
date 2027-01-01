package nl.tufa.poc.bme680.heating.domain.port;

import java.util.List;

import nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureSeries.Point;
import nl.tufa.poc.bme680.heating.domain.model.DegreeHourIndex;

/** Storage-only, independent bounded read snapshots. No collector, provider, credentials or writes. */
public interface HeatingReadRepository {
	int MAX_ROOM_ROWS = 8192;
	int MAX_ROOM_BYTES = 32 * 1024 * 1024;
	int MAX_WEATHER_ROWS = 8192;
	int MAX_SENSOR_ROWS = 100_000;
	int MAX_CHOICES = 256;
	int MAX_ENERGY_BYTES = 8 * 1024 * 1024;

	enum Status { AVAILABLE, EMPTY, ROW_LIMIT, BYTE_LIMIT, STORAGE, INVALID_PERIOD }
	record Choice(String key, String label) { }
	record Catalog(String source, List<Choice> sensors, Status sensorStatus) {
		public Catalog { sensors = List.copyOf(sensors); }
	}
	record Source(Status status, List<Point> points) {
		public Source {
			points = List.copyOf(points);
			if (status != Status.AVAILABLE && !points.isEmpty()) throw new IllegalArgumentException("Partial source not allowed");
		}
		public static Source unavailable(Status status) { return new Source(status, List.of()); }
	}
	record Energy(Status status, List<DegreeHourIndex.EnergyPeriod> periods, int pendingPeriods) {
		public Energy {
			periods = List.copyOf(periods);
			if (status != Status.AVAILABLE && !periods.isEmpty()) throw new IllegalArgumentException("Partial energy read not allowed");
		}
		public static Energy unavailable(Status status) { return new Energy(status, List.of(), 0); }
	}
	record Room(Source temperature, List<Choice> choices, int snapshots, Energy energy) {
		public Room { choices = List.copyOf(choices); }
		public Room(Source temperature, List<Choice> choices, int snapshots) {
			this(temperature, choices, snapshots, Energy.unavailable(temperature.status() == Status.AVAILABLE ? Status.EMPTY : temperature.status()));
		}
	}

	/** Current opaque credential generation, null on unavailable storage; never follows token refreshes. */
	String defaultSource();
	Catalog catalog();
	/** Metadata choices only; a bad date must not erase a valid room selection. */
	List<Choice> roomChoices(String source);
	Room room(String source, String selection, AnalysisWindow window);
	Source outdoor(AnalysisWindow window);
	Source sensor(String deviceId, AnalysisWindow window);
}
