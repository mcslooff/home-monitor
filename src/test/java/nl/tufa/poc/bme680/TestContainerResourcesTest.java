package nl.tufa.poc.bme680;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.github.dockerjava.api.model.HostConfig;

class TestContainerResourcesTest {
	@Test
	void testDisposableDatabaseHasCpuAndMemoryLimitsWithoutChangingDefaultParent() {
		var config = new HostConfig();
		TestContainerResources.apply(config, null);
		assertEquals(512L * 1024 * 1024, config.getMemory().longValue());
		assertEquals(500_000_000L, config.getNanoCPUs().longValue());
		assertNull(config.getCgroupParent());
	}

	@Test
	void testDeploymentDatabaseJoinsOnlyItsDedicatedBuildBudget() {
		var config = new HostConfig();
		String parent = "homemonitorbuild" + "a".repeat(32) + ".slice";
		TestContainerResources.apply(config, parent);
		assertEquals(parent, config.getCgroupParent());
		assertThrows(IllegalArgumentException.class, () -> TestContainerResources.apply(new HostConfig(), "other.slice"));
	}
}
