package nl.tufa.poc.bme680;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import com.google.gson.JsonObject;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.CDPSession;
import com.microsoft.playwright.Page;

/** Counts only static application scripts. Never records bodies, credentials, DOM, source traces or arbitrary URLs. */
final class BrowserJavascriptCoverage implements AutoCloseable {
	private static final Set<String> ASSETS = Set.of("admin.js", "dashboard.js", "history.js", "passkeys.js", "passkey-login.js");
	private final BrowserContext context;
	private final List<Capture> pages = new ArrayList<>();
	private final Consumer<Page> listener = this::track;
	private boolean closing;

	private BrowserJavascriptCoverage(BrowserContext context) {
		this.context = context;
		context.onPage(listener);
		context.pages().forEach(this::track);
	}

	static BrowserJavascriptCoverage capture(BrowserContext context) {
		return new BrowserJavascriptCoverage(context);
	}

	private void track(Page page) {
		var session = context.newCDPSession(page);
		session.send("Profiler.enable");
		var options = new JsonObject();
		options.addProperty("callCount", true);
		options.addProperty("detailed", true);
		session.send("Profiler.startPreciseCoverage", options);
		var capture = new Capture(page, session);
		pages.add(capture);
		// Flush at document loads and application requests. In particular a fetch
		// that completes a ceremony must be captured before the ensuing navigation
		// destroys its execution context.
		page.onLoad(loaded -> {
			if (!closing) collect(capture);
		});
		page.onRequest(request -> {
			if (!closing && Set.of("document", "fetch", "xhr").contains(request.resourceType())) {
				collect(capture);
			}
		});
	}

	@Override
	public void close() {
		closing = true;
		context.offPage(listener);
		for (var capture : pages) {
			if (!capture.page().isClosed()) {
				collect(capture);
				capture.session().send("Profiler.stopPreciseCoverage");
				capture.session().detach();
			}
		}
	}

	private void collect(Capture capture) {
		try {
			Path directory = Path.of("target/js-coverage/raw");
			Files.createDirectories(directory);
			if (capture.page().isClosed()) {
				return;
			}
			var result = capture.session().send("Profiler.takePreciseCoverage").getAsJsonArray("result");
			for (var entry : result) {
				var script = entry.getAsJsonObject();
				String url = script.get("url").getAsString();
				if (!(url.startsWith("http://") || url.startsWith("https://"))) {
					continue;
				}
				String assetPath = URI.create(url).getPath();
				String file = assetPath.substring(assetPath.lastIndexOf('/') + 1);
				if (!ASSETS.contains(file) || !(assetPath.equals("/admin/ui/assets/" + file)
						|| assetPath.equals("/dashboard/assets/" + file))) {
					continue;
				}
				try (var resource = BrowserJavascriptCoverage.class.getResourceAsStream("/static/admin/" + file)) {
					var output = new JsonObject();
					output.addProperty("file", file);
					output.addProperty("sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
							.digest(java.util.Objects.requireNonNull(resource).readAllBytes())));
					output.add("functions", script.getAsJsonArray("functions"));
					Files.writeString(directory.resolve(UUID.randomUUID() + ".json"), output.toString());
				}
			}
		} catch (Exception failure) {
			throw new IllegalStateException("Static browser coverage collection failed; details suppressed");
		}
	}

	private record Capture(Page page, CDPSession session) { }
}
