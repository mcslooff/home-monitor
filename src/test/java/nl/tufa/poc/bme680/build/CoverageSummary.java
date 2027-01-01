package nl.tufa.poc.bme680.build;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;

/** Numeric, project-level JaCoCo summary; no GitHub environment or Python required. */
public final class CoverageSummary {
	private static final List<String> METRICS = List.of("LINE", "BRANCH", "METHOD", "INSTRUCTION");

	private CoverageSummary() { }

	public static void main(String[] args) throws Exception {
		Path output = Path.of(args[1]);
		Files.deleteIfExists(output);
		var counters = read(Path.of(args[0]));
		Files.createDirectories(output.getParent());
		Files.writeString(output, json(counters));
		System.out.println("Java coverage summary: " + output);
	}

	static Map<String, Counter> read(Path report) throws Exception {
		var factory = DocumentBuilderFactory.newInstance();
		factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		// JaCoCo emits a DOCTYPE. Allow it, but never load its external DTD/entities.
		factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
		factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
		factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
		factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
		factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
		factory.setXIncludeAware(false);
		factory.setExpandEntityReferences(false);
		Element root = factory.newDocumentBuilder().parse(report.toFile()).getDocumentElement();
		if (!"report".equals(root.getTagName())) {
			throw new IllegalArgumentException("Expected a JaCoCo report");
		}
		var counters = new LinkedHashMap<String, Counter>();
		var children = root.getChildNodes();
		for (int index = 0; index < children.getLength(); index++) {
			if (children.item(index) instanceof Element element && "counter".equals(element.getTagName())
					&& METRICS.contains(element.getAttribute("type"))) {
				var counter = new Counter(Long.parseLong(element.getAttribute("covered")),
						Long.parseLong(element.getAttribute("missed")));
				if (counters.put(element.getAttribute("type"), counter) != null) {
					throw new IllegalArgumentException("Duplicate project-level coverage counter");
				}
			}
		}
		if (!counters.keySet().containsAll(METRICS)) {
			throw new IllegalArgumentException("Missing project-level coverage counters");
		}
		return counters;
	}

	static String json(Map<String, Counter> counters) {
		var metrics = new java.util.ArrayList<String>();
		for (String name : METRICS) {
			var counter = counters.get(name);
			metrics.add("\"" + name + "\":{\"covered\":" + counter.covered() + ",\"missed\":" + counter.missed() + "}");
		}
		return "{\"schema\":1,\"metrics\":{" + String.join(",", metrics) + "}}\n";
	}

	record Counter(long covered, long missed) {
		Counter {
			if (covered < 0 || missed < 0 || covered > 1_000_000_000 || missed > 1_000_000_000) {
				throw new IllegalArgumentException("Invalid coverage counter");
			}
		}
	}
}
