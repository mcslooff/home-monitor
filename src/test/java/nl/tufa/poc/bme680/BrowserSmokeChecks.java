package nl.tufa.poc.bme680;

/** Never put Playwright call logs, DOM values or exception causes in CI reports. */
final class BrowserSmokeChecks {
	enum Step {
		SETUP, LOGIN, HTTP_ACCOUNT, MQTT_CREATE, MQTT_ROTATE, HISTORY, LOGOUT, FALLBACK, DASHBOARD, CLEANUP,
		PASSKEY_REGISTRATION, PASSKEY_LOGIN
	}

	@FunctionalInterface
	interface Action {
		void run() throws Exception;
	}

	private BrowserSmokeChecks() { }

	static void run(Step step, Action action) {
		try {
			action.run();
		} catch (Exception | AssertionError failure) {
			if (failure instanceof RedactedFailure) {
				// Resource cleanup may have attached a sensitive suppressed exception.
				throw new RedactedFailure(failure.getMessage());
			}
			if (failure instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			// Do not retain the cause/suppressed exceptions: they may contain entered credentials.
			String location = java.util.Arrays.stream(failure.getStackTrace())
					.filter(frame -> frame.getClassName().equals(AdminBrowserIT.class.getName())
							|| frame.getClassName().equals(PasskeyRegistrationIT.class.getName()))
					.findFirst().map(frame -> frame.getMethodName() + ":" + frame.getLineNumber()).orElse("setup/driver");
			throw new RedactedFailure("Browser smoke failed during " + step + " at " + location + " ("
					+ failure.getClass().getSimpleName() + "). Sensitive details suppressed. "
					+ "Run the full Maven lifecycle: mvn clean verify (rootless Podman: mvn -Ppodman clean verify). "
					+ "Maven installs pinned Chromium; check README.md for required Linux libraries and TLS tools.");
		}
	}

	private static final class RedactedFailure extends AssertionError {
		private static final long serialVersionUID = 1L;

		private RedactedFailure(String message) {
			super(message);
		}
	}
}
