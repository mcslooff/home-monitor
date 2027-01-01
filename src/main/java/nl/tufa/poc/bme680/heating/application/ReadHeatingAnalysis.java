package nl.tufa.poc.bme680.heating.application;

import java.util.List;

import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.heating.domain.model.AnalysisWindow;
import nl.tufa.poc.bme680.heating.domain.model.DegreeHourIndex;
import nl.tufa.poc.bme680.heating.domain.model.NetCooling;
import nl.tufa.poc.bme680.heating.domain.model.HeatingEnergy;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureOverview;
import nl.tufa.poc.bme680.heating.domain.model.TemperatureSeries;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Source;
import nl.tufa.poc.bme680.heating.domain.port.HeatingReadRepository.Status;

/** On-demand read-only analysis, intentionally not part of the dashboard refresh loop. */
@RequiredArgsConstructor
public final class ReadHeatingAnalysis {
	private final HeatingReadRepository repository;

	public record Report(AnalysisWindow window, String source, String selection, String sensor,
			List<HeatingReadRepository.Choice> choices, int snapshots, Series room, Series outdoor, Series extra,
			List<NetCooling.Rate> cooling, HeatingEnergy.Analysis energy, Status energyReadStatus, int pendingEnergyPeriods,
			boolean selectionKnown, List<HeatingReadRepository.Choice> sensors, Status sensorCatalogStatus) {
		public Report { choices = List.copyOf(choices); cooling = List.copyOf(cooling); sensors = List.copyOf(sensors); }
		public DegreeHourIndex.Status energyStatus() { return energy.total().status(); }
	}
	public record Series(String label, Status status, TemperatureOverview overview) { }
	public record Options(String source, List<HeatingReadRepository.Choice> choices,
			List<HeatingReadRepository.Choice> sensors, Status sensorCatalogStatus) {
		public Options { choices = List.copyOf(choices); sensors = List.copyOf(sensors); }
		public boolean roomKnown(String key) { return choices.stream().anyMatch(choice -> choice.key().equals(key)); }
		public boolean sensorKnown(String key) { return sensors.stream().anyMatch(choice -> choice.key().equals(key)); }
	}

	public Options options(String requestedSource) {
		var catalog = repository.catalog();
		String source = requestedSource != null && requestedSource.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
				? requestedSource : catalog.source();
		return new Options(source, repository.roomChoices(source), catalog.sensors(), catalog.sensorStatus());
	}

	public String source(String requestedSource) {
		if (requestedSource != null && !requestedSource.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
			throw new IllegalArgumentException("Invalid credential generation");
		}
		return requestedSource == null ? repository.defaultSource() : requestedSource;
	}

	public Report read(AnalysisWindow window, String requestedSource, String selection, String sensor) {
		if (selection != null && !selection.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid room selection");
		if (sensor != null && !sensor.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("Invalid sensor selection");
		if (requestedSource != null && !requestedSource.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
			throw new IllegalArgumentException("Invalid credential generation");
		}
		var catalog = repository.catalog();
		String source = requestedSource == null ? catalog.source() : requestedSource;
		var room = source == null ? new HeatingReadRepository.Room(Source.unavailable(Status.STORAGE), List.of(), 0)
				: repository.room(source, selection, window);
		var choices = room.temperature().status() == Status.EMPTY ? repository.roomChoices(source) : room.choices();
		var chosen = choices.stream().filter(choice -> choice.key().equals(selection)).findFirst();
		String label = chosen.map(HeatingReadRepository.Choice::label).orElse(selection == null ? "Kies een ruimte" : "Gekozen ruimte");
		var indoor = new TemperatureSeries("remeha:" + source + ":" + selection,
				chosen.isPresent() ? room.temperature().points() : List.of());
		var cooling = NetCooling.calculate(window, indoor);
		var outdoor = repository.outdoor(window);
		var outside = new TemperatureSeries("knmi:06344", outdoor.points());
		var energy = HeatingEnergy.calculate(window, room.energy().periods(), indoor, outside);
		var extra = sensor == null ? Source.unavailable(Status.EMPTY) : repository.sensor(sensor, window);
		String sensorName = catalog.sensors().stream().filter(choice -> choice.key().equals(sensor)).map(HeatingReadRepository.Choice::label)
				.findFirst().orElse("Extra sensor");
		return new Report(window, source, selection, sensor, choices, room.snapshots(),
				series(window, label + " · thermostaat", room.temperature(), indoor),
				series(window, "Buiten · KNMI Rotterdam Airport", outdoor, outside),
				series(window, sensor == null ? "Geen extra sensor" : sensorName + " · extra sensor", extra,
						new TemperatureSeries("sensor:" + sensor, extra.points())),
				cooling, energy, room.energy().status(), room.energy().pendingPeriods(), selection == null || chosen.isPresent(),
				catalog.sensors(), catalog.sensorStatus());
	}

	private Series series(AnalysisWindow window, String label, Source source, TemperatureSeries points) {
		return new Series(label, source.status(), TemperatureOverview.from(window, points));
	}
}
