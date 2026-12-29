package nl.tufa.poc.bme680;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.mariadb.MariaDBContainer;

import com.github.dockerjava.api.model.HostConfig;

/** Bounds disposable databases; deployment builds additionally share a verified aggregate systemd budget. */
public final class TestContainerResources {
	private static final long MEMORY = 512L * 1024 * 1024;
	private static final long CPU = 500_000_000L;

	private TestContainerResources() { }

	public static MariaDBContainer limited(MariaDBContainer container) {
		String parent = System.getenv("HOME_MONITOR_TEST_CGROUP_PARENT");
		return container.withCreateContainerCmdModifier(command -> apply(command.getHostConfig(), parent));
	}

	static void apply(HostConfig config, String parent) {
		config.withMemory(MEMORY).withNanoCPUs(CPU);
		if (parent != null && !parent.isBlank()) {
			if (!parent.matches("homemonitorbuild[a-f0-9]{32}\\.slice")) {
				throw new IllegalArgumentException("Invalid isolated test build budget");
			}
			config.withCgroupParent(parent);
		}
	}

	public static void verify(MariaDBContainer container) {
		String parent = System.getenv("HOME_MONITOR_TEST_CGROUP_PARENT");
		if (parent == null || parent.isBlank()) {
			return;
		}
		var details = DockerClientFactory.instance().client().inspectContainerCmd(container.getContainerId()).exec();
		try {
			String group = Files.readString(Path.of("/proc/" + details.getState().getPidLong() + "/cgroup"));
			if (!java.util.Arrays.asList(group.split("/")).contains(parent)) {
				throw new IllegalStateException("Disposable database is outside the aggregate build budget");
			}
		} catch (IOException failure) {
			throw new IllegalStateException("Cannot verify disposable database build budget");
		}
	}
}
