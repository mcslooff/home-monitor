package nl.tufa.poc.bme680.build;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.testcontainers.DockerClientFactory;

import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;

/** Fails before the expensive suite; never installs host packages or changes trust. */
public final class BuildPrerequisites {
	private BuildPrerequisites() { }

	public static void main(String[] args) throws Exception {
		if ("browser".equals(args[0])) {
			try (var playwright = Playwright.create(new Playwright.CreateOptions()
					.setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "0")));
					var browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true))) {
				System.out.println("Pinned Chromium headless shell and native dependencies are available.");
			} catch (RuntimeException failure) {
				throw new IllegalStateException("Pinned Chromium cannot start. Check the Linux browser libraries in README.md; "
						+ "Maven does not install OS packages or fall back to a system browser.", failure);
			}
			return;
		}
		requireSupportedRuntime(System.getProperty("os.name"), System.getProperty("os.arch"),
				Runtime.version().feature(), args[1]);
		rejectExternalDatabase(System.getenv());
		tool("git", "--version");
		tool("openssl", "version");
		tool("certutil", "-H");
		try {
			DockerClientFactory.instance().client().pingCmd().exec();
		} catch (RuntimeException failure) {
			throw new IllegalStateException("No reachable Docker-compatible engine. Start your engine/socket first; "
					+ "for rootless Linux Podman use mvn -Ppodman clean verify. Maven starts no host services.", failure);
		}
		System.out.println("Host tools and container engine are available; full disposable-database verification selected.");
	}

	static void requireSupportedRuntime(String os, String architecture, int javaFeature, String maven) {
		if (!"Linux".equals(os) || !java.util.Set.of("amd64", "x86_64", "aarch64", "arm64").contains(architecture)) {
			throw new IllegalStateException("Full verification supports Linux amd64/ARM64; see README.md for host prerequisites.");
		}
		if (javaFeature != 21) {
			throw new IllegalStateException("Use JDK 21 for this verified build.");
		}
		String[] version = maven.split("[.-]");
		if (version.length < 3 || Integer.parseInt(version[0]) < 3
				|| Integer.parseInt(version[0]) == 3 && (Integer.parseInt(version[1]) < 9
				|| Integer.parseInt(version[1]) == 9 && Integer.parseInt(version[2]) < 9)) {
			throw new IllegalStateException("Use Maven 3.9.9 or newer.");
		}
	}

	static void rejectExternalDatabase(Map<String, String> environment) {
		if (environment.keySet().stream().anyMatch(key -> key.startsWith("TEST_DATABASE_") || key.startsWith("TEST_MIGRATION_DATABASE_"))) {
			throw new IllegalStateException("Full verify requires disposable MariaDB: unset TEST_DATABASE_* and TEST_MIGRATION_DATABASE_*. "
					+ "An external database is only supported for explicitly selected, limited tests; it is not full-suite evidence.");
		}
	}

	private static void tool(String executable, String argument) throws Exception {
		var process = new ProcessBuilder(executable, argument)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
		// Check the selected executable explicitly, but never print PATH or the environment.
		boolean present = java.util.Arrays.stream(System.getenv("PATH").split(java.io.File.pathSeparator))
				.map(directory -> Path.of(directory, executable)).anyMatch(Files::isExecutable);
		if (!present) {
			throw new IllegalStateException("Missing host tool " + executable + "; install the prerequisites documented in README.md.");
		}
		var child = process.start();
		if (!child.waitFor(15, TimeUnit.SECONDS)) {
			child.destroyForcibly();
			throw new IllegalStateException("Host tool " + executable + " timed out.");
		}
		// NSS certutil uses exit 1 for its help output.
		if (child.exitValue() != 0 && !("certutil".equals(executable) && child.exitValue() == 1)) {
			throw new IllegalStateException("Host tool " + executable + " is not usable; check README.md.");
		}
	}
}
