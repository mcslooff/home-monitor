package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.Set;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import nl.tufa.poc.bme680.App;
import nl.tufa.poc.bme680.DatabaseFixture;
import nl.tufa.poc.bme680.DatabaseFixtureExtension;
import nl.tufa.poc.bme680.identity.application.UserAdministrationService;
import nl.tufa.poc.bme680.identity.application.UserSummary;
import nl.tufa.poc.bme680.identity.application.UserManagementException;
import nl.tufa.poc.bme680.identity.application.IssuedMqttCredential;
import nl.tufa.poc.bme680.identity.application.MqttAdministrationService;
import nl.tufa.poc.bme680.identity.domain.model.HttpUser.Role;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity.Kind;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.domain.port.MqttIdentityRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataHttpUserRepository;
import nl.tufa.poc.bme680.identity.infrastructure.persistence.SpringDataMqttIdentityRepository;
import nl.tufa.poc.bme680.security.WebSecurity;
import nl.tufa.poc.bme680.security.StoredUserDetails;
import tools.jackson.databind.json.JsonMapper;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith({OutputCaptureExtension.class, DatabaseFixtureExtension.class})
class HttpUserSecurityIT {
	private final String prefix = "web" + UUID.randomUUID().toString().replace("-", "");
	private final String admin = prefix + "admin";
	private final String adminPassword = "test-" + UUID.randomUUID();
	private DatabaseFixture database;
	private ConfigurableApplicationContext context;
	private MockMvc mvc;
	private final JsonMapper json = JsonMapper.builder().build();
	private final List<Long> dashboardAccounts = new ArrayList<>();

	@AfterEach
	void disableOwnedDashboardAccounts() {
		var service = context.getBean(UserAdministrationService.class);
		var users = context.getBean(HttpUserRepository.class);
		try {
			for (long id : dashboardAccounts) {
				if (users.findById(id).filter(user -> user.enabled()).isPresent()) {
					service.setEnabled(administratorId(), id, false);
				}
			}
		} finally {
			dashboardAccounts.clear();
		}
	}

	@BeforeAll
	void start(DatabaseFixture fixture) throws Exception {
		database = fixture;
		openApplication(adminPassword);
	}

	@AfterAll
	void close() {
		try {
			if (context != null) {
				// Only remove this suite's own rows, even with an external test database.
				context.getBean(nl.tufa.poc.bme680.measurement.infrastructure.persistence.MeasurementConstraintProbeRepository.class)
						.deleteOwnedMeasurements(prefix + "%");
				var probes = context.getBean(nl.tufa.poc.bme680.identity.infrastructure.persistence.IdentityConstraintProbeRepository.class);
				probes.deleteGrants(prefix + "%");
				probes.deleteMqttReservations(prefix + "%");
				var mqtt = context.getBean(SpringDataMqttIdentityRepository.class);
				mqtt.findAll().stream().filter(identity -> identity.getUsername().startsWith(prefix))
						.forEach(identity -> mqtt.deleteById(identity.getId()));
				var users = context.getBean(SpringDataHttpUserRepository.class);
				users.findAll().stream().filter(user -> user.getUsername().startsWith(prefix))
						.forEach(user -> users.deleteById(user.getId()));
				context.getBean(nl.tufa.poc.bme680.identity.infrastructure.persistence.IdentityConstraintProbeRepository.class)
						.deleteHttpReservations(prefix + "%");
			}
		} finally {
			if (context != null) {
				context.close();
			}
			if (database != null) {
				database.close();
			}
		}
	}

	@Test
	void testAdminPasskeyFeatureFormHonorsCsrfAndChangesDurableStatusWithoutTouchingCredentials() throws Exception {
		assertTrue(database.isDisposable(), "Feature control proof requires disposable data");
		var features = context.getBean(nl.tufa.poc.bme680.identity.application.PasskeyFeatureService.class);
		var before = features.current();
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		var actor = context.getBean(HttpUserRepository.class).findById(administratorId()).orElseThrow();
		try {
			String path = "/admin/ui/passkeys";
			var page = mvc.perform(get(path).session(session).with(HttpUserSecurityIT::passkeyRequest))
					.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store")))
					.andReturn();
			assertFalse(page.getResponse().getContentAsString().contains("name=\"confirmed\""));
			String nonce = (String) page.getModelAndView().getModel().get("nonce");
			mvc.perform(post(path).session(session).with(HttpUserSecurityIT::passkeyRequest)
					.param("nonce", nonce).param("revision", Long.toString(before.revision()))
					.param("administratorPassword", adminPassword).param("registrationEnabled", "true"))
					.andExpect(status().isForbidden());
			assertEquals(before, features.current());
			mvc.perform(post(path).session(session).with(csrf()).with(HttpUserSecurityIT::passkeyRequest)
					.param("nonce", nonce).param("revision", Long.toString(before.revision()))
					.param("administratorPassword", adminPassword).param("registrationEnabled", "true"))
					.andExpect(status().isSeeOther()).andExpect(header().string("Location", path + "?saved"));
			assertTrue(features.current().registrationEnabled());
			assertFalse(features.current().loginEnabled());
			assertEquals(actor, context.getBean(HttpUserRepository.class).findById(actor.id()).orElseThrow());
		} finally {
			features.change(actor.id(), actor.sessionRevision(), adminPassword, features.current().revision(),
					before.registrationEnabled(), before.loginEnabled());
		}
	}

	@Test
	void testOwnPasskeyManagementUsesFreshPasswordCsrfAndNonceThenInvalidatesAllOldSessions() throws Exception {
		assertTrue(database.isDisposable(), "Credential mutation checks require disposable data");
		var service = context.getBean(UserAdministrationService.class);
		var account = service.create(prefix + "managekeys", "fixture-management-password", true, Set.of(Role.USER));
		dashboardAccounts.add(account.id());
		var first = seedOwnPasskey(account.id(), "First device");
		var second = seedOwnPasskey(account.id(), "Second device");
		var session = browserLogin(account.username(), "fixture-management-password", new MockHttpSession());
		var other = browserLogin(account.username(), "fixture-management-password", new MockHttpSession());
		mvc.perform(post("/account/passkeys/confirm").session(session).with(csrf())
				.with(HttpUserSecurityIT::passkeyRequest).param("password", "fixture-management-password"))
				.andExpect(status().isSeeOther()).andExpect(header().string("Location", "/account/passkeys"));
		String labelPath = "/account/passkeys/" + first.base64Url() + "/label";
		var form = mvc.perform(get(labelPath).session(session).with(HttpUserSecurityIT::passkeyRequest))
				.andExpect(status().isOk()).andReturn().getModelAndView().getModel();
		String nonce = (String) form.get("nonce");
		mvc.perform(post(labelPath).session(session).with(HttpUserSecurityIT::passkeyRequest)
				.param("nonce", nonce).param("label", "Renamed device").param("confirmed", "true"))
				.andExpect(status().isForbidden());
		mvc.perform(post(labelPath).session(session).with(csrf()).with(HttpUserSecurityIT::passkeyRequest)
				.param("nonce", nonce).param("label", "Renamed device").param("confirmed", "true"))
				.andExpect(status().isSeeOther());
		var repository = context.getBean(nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository.class);
		var transaction = context.getBean(nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction.class);
		assertEquals("Renamed device", transaction.execute(() -> repository.findActiveById(first)).orElseThrow().label());
		var users = context.getBean(HttpUserRepository.class);
		assertEquals(0, users.findById(account.id()).orElseThrow().sessionRevision());
		for (var key : List.of(first, second)) {
			String revokePath = "/account/passkeys/" + key.base64Url() + "/revoke";
			var revoke = mvc.perform(get(revokePath).session(session).with(HttpUserSecurityIT::passkeyRequest))
					.andExpect(status().isOk()).andReturn().getModelAndView().getModel();
			mvc.perform(post(revokePath).session(session).with(csrf()).with(HttpUserSecurityIT::passkeyRequest)
					.param("nonce", (String) revoke.get("nonce")).param("confirmed", "true"))
					.andExpect(status().isSeeOther()).andExpect(header().string("Location", "/login?accountChanged"));
			assertTrue(session.isInvalid());
			assertTrue(transaction.execute(() -> repository.findActiveById(key)).isEmpty());
			session = browserLogin(account.username(), "fixture-management-password", new MockHttpSession());
			mvc.perform(post("/account/passkeys/confirm").session(session).with(csrf())
					.with(HttpUserSecurityIT::passkeyRequest).param("password", "fixture-management-password"))
					.andExpect(status().isSeeOther());
		}
		mvc.perform(get("/dashboard").session(other)).andExpect(redirectedUrlPattern("/login*"));
		assertTrue(other.isInvalid());
		assertTrue(transaction.execute(() -> repository.findActive(account.id())).isEmpty());
		assertEquals(2, users.findById(account.id()).orElseThrow().sessionRevision());
	}

	@Test
	void testExplicitAdministratorRecoveryReplacesPasswordRevokesKeysAndKeepsRolesAndStatus() throws Exception {
		assertTrue(database.isDisposable(), "Credential recovery requires disposable data");
		var service = context.getBean(UserAdministrationService.class);
		var account = service.create(prefix + "recoverkeys", "fixture-original-password", true, Set.of(Role.USER));
		dashboardAccounts.add(account.id());
		var key = seedOwnPasskey(account.id(), "Recovery device");
		var oldSession = browserLogin(account.username(), "fixture-original-password", new MockHttpSession());
		var administrator = browserLogin(admin, adminPassword, new MockHttpSession());
		String path = "/admin/ui/users/" + account.id() + "/credential-recovery";
		var preview = mvc.perform(get(path).session(administrator).with(HttpUserSecurityIT::passkeyRequest))
				.andExpect(status().isOk()).andReturn();
		assertFalse(preview.getResponse().getContentAsString().contains(adminPassword));
		String nonce = (String) preview.getModelAndView().getModel().get("nonce");
		mvc.perform(post(path).session(administrator).with(csrf()).with(HttpUserSecurityIT::passkeyRequest)
				.param("nonce", nonce).param("username", account.username()).param("administratorPassword", adminPassword)
				.param("password", "fixture-recovered-password").param("passwordConfirmation", "fixture-recovered-password")
				.param("confirmed", "true"))
				.andExpect(status().isSeeOther())
				.andExpect(header().string("Location", "/admin/ui/users/" + account.id() + "?result=recovered"));
		var recovered = context.getBean(HttpUserRepository.class).findById(account.id()).orElseThrow();
		assertEquals(account.roles(), recovered.roles());
		assertTrue(recovered.enabled());
		assertEquals(1, recovered.sessionRevision());
		var transaction = context.getBean(nl.tufa.poc.bme680.identity.application.port.UserAdministrationTransaction.class);
		var repository = context.getBean(nl.tufa.poc.bme680.identity.domain.port.PasskeyRepository.class);
		assertTrue(transaction.execute(() -> repository.findActiveById(key)).isEmpty());
		assertTrue(transaction.execute(() -> repository.isCredentialIdReserved(key)));
		mvc.perform(get("/dashboard").session(oldSession)).andExpect(redirectedUrlPattern("/login*"));
		assertTrue(oldSession.isInvalid());
		var replacement = browserLogin(account.username(), "fixture-recovered-password", new MockHttpSession());
		mvc.perform(get("/dashboard").session(replacement)).andExpect(status().isOk());
	}

	private nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes seedOwnPasskey(long accountId, String label) {
		var storage = context.getBean(nl.tufa.poc.bme680.identity.application.PasskeyStorageService.class);
		var account = context.getBean(HttpUserRepository.class).findById(accountId).orElseThrow();
		var proof = new nl.tufa.poc.bme680.identity.application.PasskeyAccess(
				accountId, account.sessionRevision(), java.time.Instant.now(), null);
		var handle = storage.userHandle(proof);
		var id = new nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes(UUID.randomUUID().toString()
				.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
		storage.register(proof, nl.tufa.poc.bme680.identity.domain.model.PasskeyCredential.builder().credentialId(id)
				.userHandle(handle).label(label).createdAt(java.time.Instant.now()).uvInitialized(true).transports(Set.of("internal"))
				.publicKey(new nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes(new byte[32]))
				.attestationObject(new nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes(new byte[32]))
				.attestationClientDataJson(new nl.tufa.poc.bme680.identity.domain.model.PasskeyBytes(new byte[32])).build());
		return id;
	}

	private static org.springframework.mock.web.MockHttpServletRequest passkeyRequest(
			org.springframework.mock.web.MockHttpServletRequest request) {
		request.setSecure(true);
		request.setServerName("pai01.home");
		request.setServerPort(8443);
		request.addHeader("Origin", nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRegistrationSettings.CANONICAL_ORIGIN);
		return request;
	}

	@Test
	void testSharedLoginChoosesAnAccessibleHomeFromCanonicalAndLegacyEntrances() throws Exception {
		var roles = List.of(Set.of(Role.USER), Set.of(Role.ADMIN), Set.of(Role.USER, Role.ADMIN), Set.of(Role.SENSOR));
		for (int index = 0; index < roles.size(); index++) {
			String name = prefix + "sharedentry" + index;
			String password = "test-shared-entry-secret";
			dashboardAccount(name, password, roles.get(index));
			for (String entry : List.of("/login", "/admin/ui/login", "/dashboard/login")) {
				String expected = roles.get(index).contains(Role.USER) ? "/dashboard"
						: roles.get(index).contains(Role.ADMIN) ? "/admin/ui" : "/login";
				if (entry.equals("/admin/ui/login") && roles.get(index).contains(Role.ADMIN)) {
					expected = "/admin/ui";
				}
				var result = mvc.perform(post(entry).with(csrf()).param("username", name).param("password", password))
						.andExpect(redirectedUrl(expected)).andReturn();
				var session = (MockHttpSession) result.getRequest().getSession(false);
				if (expected.equals("/login")) {
					mvc.perform(get("/login").session(session)).andExpect(status().isOk())
							.andExpect(content().string(containsString("<h1>Geen webtoegang</h1>")))
							.andExpect(content().string(containsString("Afmelden en ander account gebruiken")))
							.andExpect(content().string(not(containsString("Aanmelden mislukt"))));
				} else {
					mvc.perform(get(expected).session(session)).andExpect(status().isOk())
							.andExpect(content().string(containsString("aria-label=\"Hoofdnavigatie\"")));
				}
				mvc.perform(post("/logout").session(session).with(csrf())).andExpect(redirectedUrl("/login"));
				assertTrue(session.isInvalid());
			}
		}
	}

	@Test
	void testSharedLoginRetainsOnlyTheReadOnlyDestinationAndFailureKeepsSafeContext() throws Exception {
		String target = "/dashboard/weather/history?metric=ta&range=4d";
		String login = "/login?next=%2Fdashboard%2Fweather%2Fhistory%3Fmetric%3Dta%26range%3D4d";
		mvc.perform(get(java.net.URI.create(target))).andExpect(redirectedUrl(login));
		mvc.perform(get(java.net.URI.create(target)).header("HX-Request", "true"))
				.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", login));
		mvc.perform(get(java.net.URI.create(login))).andExpect(status().isOk())
				.andExpect(content().string(containsString("name=\"next\"")))
				.andExpect(content().string(containsString("value=\"/dashboard/weather/history?metric=ta&amp;range=4d\"")));
		String name = prefix + "sharedtarget";
		String password = "test-shared-target-secret";
		dashboardAccount(name, password, Set.of(Role.USER));
		var failed = mvc.perform(post("/login").with(csrf()).param("username", name).param("password", "incorrect").param("next", target))
				.andExpect(redirectedUrl(login + "&error")).andReturn();
		var anonymous = (MockHttpSession) failed.getRequest().getSession(false);
		var retry = mvc.perform(get(java.net.URI.create(login + "&error")).session(anonymous))
				.andExpect(status().isOk()).andReturn();
		assertEquals(name, retry.getModelAndView().getModel().get("loginUsername"));
		assertFalse(retry.getResponse().getContentAsString().contains("incorrect"));
		assertEquals("", mvc.perform(get(java.net.URI.create(login + "&error")).session(anonymous))
				.andReturn().getModelAndView().getModel().get("loginUsername"));
		var result = mvc.perform(post("/login").with(csrf()).param("username", name).param("password", password)
				.param("next", target)).andExpect(redirectedUrl(target)).andReturn();
		var session = (MockHttpSession) result.getRequest().getSession(false);
		String canonical = mvc.perform(get(java.net.URI.create(target)).session(session))
				.andExpect(status().isFound()).andReturn().getResponse().getRedirectedUrl();
		assertTrue(canonical.startsWith("/dashboard/weather/history?metric=ta&from="));
		assertFalse(canonical.contains("range="));
		mvc.perform(get(java.net.URI.create(canonical)).session(session)).andExpect(status().isOk());
		mvc.perform(post("/admin/ui/users").with(csrf()).param("username", name).param("password", password))
				.andExpect(redirectedUrl("/login"));
	}

	@Test
	void testBrowserRoleDescriptionsMatchDashboardAndIngestionAccess() throws Exception {
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		String root = "/admin/ui/users";
		long id = administratorId();
		for (String path : List.of("/admin/ui", root + "/new", root + "/" + id, root + "/" + id + "/roles")) {
			mvc.perform(get(path).session(session)).andExpect(status().isOk())
					.andExpect(content().string(containsString("historische metingen")))
					.andExpect(content().string(containsString("ADMIN geeft niet automatisch USER- of SENSOR-toegang.")))
					.andExpect(content().string(not(containsString("Het meetdashboard is nog niet beschikbaar"))))
					.andExpect(content().string(not(containsString("worden afzonderlijk ontwikkeld"))));
		}
		for (String path : List.of(root + "/new", root + "/" + id + "/roles")) {
			var result = mvc.perform(get(path).session(session)).andExpect(status().isOk())
					.andExpect(content().string(containsString("Actuele en historische metingen bekijken via het meetdashboard.")))
					.andExpect(content().string(containsString("Accounts en toegangsrechten beheren.")))
					.andExpect(content().string(containsString("Meetgegevens versturen via de HTTP-API. Geen MQTT-toegang.")))
					.andReturn();
			assertEquals(path.endsWith("/new") ? Set.of(Role.USER) : context.getBean(UserAdministrationService.class).get(id).roles(),
					result.getModelAndView().getModel().get("selectedRoles"));
		}
	}

	@Test
	void testHttpBrowserAccountLifecycleUsesSharedServicesAndNeverReturnsPasswords() throws Exception {
		String root = "/admin/ui/users";
		String name = prefix + "httpui";
		String password = "test-httpui-password";
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		mvc.perform(get(root).session(session)).andExpect(status().isOk());
		var form = mvc.perform(get(root + "/new").session(session)).andExpect(status().isOk())
				.andReturn().getModelAndView().getModel();
		var created = mvc.perform(post(root).session(session).with(csrf())
				.param("nonce", (String) form.get("nonce")).param("username", name)
				.param("password", password).param("passwordConfirmation", password)
				.param("roles", "USER", "SENSOR").param("enabled", "true").param("confirmed", "true"))
				.andExpect(status().isSeeOther()).andReturn().getResponse();
		assertFalse(created.getContentAsString().contains(password));
		var service = context.getBean(UserAdministrationService.class);
		var account = service.list().stream().filter(user -> user.username().equals(name)).findFirst().orElseThrow();
		long id = account.id();
		assertEquals(root + "/" + id + "?result=created", created.getHeader("Location"));
		assertEquals(Set.of(Role.USER, Role.SENSOR), account.roles());
		mvc.perform(get(root).session(session).param("q", name.toUpperCase(java.util.Locale.ROOT)).param("role", "SENSOR"))
				.andExpect(status().isOk()).andExpect(content().string(containsString(name)))
				.andExpect(content().string(containsString("USER")))
				.andExpect(content().string(containsString("SENSOR")));
		mvc.perform(get(root + "/" + id).session(session).header("HX-Request", "true"))
				.andExpect(status().isOk()).andExpect(content().string(not(containsString("<html"))))
				.andExpect(content().string(not(containsString(password))))
				.andExpect(content().string(not(containsString("{bcrypt}"))));
		form = userForm(session, id, "roles");
		String rolesNonce = (String) form.get("nonce");
		mvc.perform(post(root + "/" + id + "/roles").session(session).with(csrf())
				.param("nonce", rolesNonce).param("roles", "USER", "ADMIN").param("confirmed", "true"))
				.andExpect(status().isSeeOther()).andExpect(redirectedUrl(root + "/" + id + "?result=roles"));
		mvc.perform(post(root + "/" + id + "/roles").session(session).with(csrf())
				.param("nonce", rolesNonce).param("roles", "USER", "ADMIN").param("confirmed", "true"))
				.andExpect(status().isConflict());
		var targetSession = browserLogin(name, password, new MockHttpSession());
		form = userForm(session, id, "password");
		String replacement = "test-httpui-replacement";
		mvc.perform(post(root + "/" + id + "/password").session(session).with(csrf()).header("HX-Request", "true")
				.param("nonce", (String) form.get("nonce")).param("password", replacement)
				.param("passwordConfirmation", replacement).param("confirmed", "true"))
				.andExpect(status().isOk()).andExpect(header().string("HX-Redirect", root + "/" + id + "?result=password"))
				.andExpect(content().string(not(containsString(replacement))));
		mvc.perform(get(root).session(targetSession)).andExpect(redirectedUrlPattern("/login*"));
		assertTrue(targetSession.isInvalid());
		assertEquals(Set.of(Role.USER, Role.ADMIN), service.get(id).roles());
		for (boolean enabled : new boolean[]{false, true}) {
			form = userForm(session, id, "enabled");
			mvc.perform(post(root + "/" + id + "/enabled").session(session).with(csrf())
					.param("nonce", (String) form.get("nonce")).param("enabled", Boolean.toString(enabled)).param("confirmed", "true"))
					.andExpect(status().isSeeOther());
			assertEquals(enabled, service.get(id).enabled());
		}
		form = userForm(session, id, "delete");
		var invalid = mvc.perform(post(root + "/" + id + "/delete").session(session).with(csrf())
				.param("nonce", (String) form.get("nonce")).param("username", "different-name").param("confirmed", "true"))
				.andExpect(status().isBadRequest()).andReturn().getModelAndView().getModel();
		mvc.perform(post(root + "/" + id + "/delete").session(session).with(csrf())
				.param("nonce", (String) invalid.get("nonce")).param("username", name).param("confirmed", "true"))
				.andExpect(status().isSeeOther()).andExpect(redirectedUrl(root + "?result=deleted"));
		mvc.perform(get(root + "/" + id).session(session)).andExpect(status().isNotFound());
		form = mvc.perform(get(root + "/new").session(session)).andReturn().getModelAndView().getModel();
		mvc.perform(post(root).session(session).with(csrf()).param("nonce", (String) form.get("nonce"))
				.param("username", name).param("password", password).param("passwordConfirmation", password)
				.param("roles", "USER").param("enabled", "true").param("confirmed", "true"))
				.andExpect(status().isConflict()).andExpect(content().string(containsString("permanent gereserveerd")))
				.andExpect(content().string(not(containsString(password))));
	}

	@Test
	void testHttpBrowserValidationHasSafeFieldsInFragmentsAndRequiresFreshConfirmation() throws Exception {
		String root = "/admin/ui/users";
		String name = prefix + "draft";
		String password = "é".repeat(40);
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		var form = mvc.perform(get(root + "/new").session(session)).andReturn().getModelAndView().getModel();
		mvc.perform(post(root).session(session).with(csrf()).header("HX-Request", "true")
				.param("nonce", (String) form.get("nonce")).param("username", name).param("password", password)
				.param("passwordConfirmation", password).param("roles", "USER", "SENSOR").param("enabled", "false"))
				.andExpect(status().isBadRequest()).andExpect(content().string(not(containsString("<html"))))
				.andExpect(content().string(containsString("value=\"" + name + "\"")))
				.andExpect(content().string(containsString("aria-invalid=\"true\"")))
				.andExpect(content().string(containsString("Bevestig de getoonde gegevens")))
				.andExpect(content().string(not(containsString(password))))
				.andExpect(content().string(not(containsString("value=\"test-"))));
		assertTrue(context.getBean(HttpUserRepository.class).findByUsername(name).isEmpty());
		var target = context.getBean(UserAdministrationService.class).create(prefix + "validation", "test-validation-secret", false, Set.of(Role.SENSOR));
		form = userForm(session, target.id(), "roles");
		mvc.perform(post(root + "/" + target.id() + "/roles").session(session).with(csrf()).header("HX-Request", "true")
				.param("nonce", (String) form.get("nonce")).param("confirmed", "true"))
				.andExpect(status().isBadRequest()).andExpect(content().string(containsString("Kies ten minste één rol.")));
		form = userForm(session, target.id(), "password");
		mvc.perform(post(root + "/" + target.id() + "/password").session(session).with(csrf())
				.param("nonce", (String) form.get("nonce")).param("password", "test-new-http-secret")
				.param("passwordConfirmation", "test-other-http-secret").param("confirmed", "true"))
				.andExpect(status().isBadRequest()).andExpect(content().string(containsString("komen niet overeen")))
				.andExpect(content().string(not(containsString("test-new-http-secret"))));
		assertFalse(context.getBean(UserAdministrationService.class).get(target.id()).enabled());
	}

	@Test
	void testHttpBrowserAuthorizationCsrfAndSelfProtectionUseCurrentActor() throws Exception {
		String root = "/admin/ui/users";
		var service = context.getBean(UserAdministrationService.class);
		var user = service.create(prefix + "nonadminui", "test-nonadmin-secret", true, Set.of(Role.USER));
		var nonAdmin = browserLogin(user.username(), "test-nonadmin-secret", new MockHttpSession());
		mvc.perform(get(root).session(nonAdmin)).andExpect(status().isForbidden());
		mvc.perform(post(root + "/" + administratorId() + "/roles").session(nonAdmin).with(csrf()).param("roles", "USER"))
				.andExpect(status().isForbidden());
		mvc.perform(get(root)).andExpect(status().is3xxRedirection());
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		mvc.perform(post(root).session(session)).andExpect(status().isForbidden());
		mvc.perform(post(root).session(session).contentType("application/json").content("{}")).andExpect(status().isForbidden());
		long id = administratorId();
		for (String operation : new String[]{"enabled", "roles", "delete"}) {
			var form = userForm(session, id, operation);
			mvc.perform(post(root + "/" + id + "/" + operation).session(session).with(csrf())
					.param("nonce", (String) form.get("nonce")).param("roles", "USER").param("enabled", "false")
					.param("username", admin).param("actorId", Long.toString(user.id())).param("confirmed", "true"))
					.andExpect(status().isConflict()).andExpect(content().string(containsString("Je kunt je eigen")));
		}
		assertTrue(service.get(id).enabled());
		assertTrue(service.get(id).roles().contains(Role.ADMIN));
	}

	@Test
	void testHttpBrowserOwnPasswordAndRoleChangesEndOwnSessionWithoutShowingPasswords() throws Exception {
		String root = "/admin/ui/users";
		var service = context.getBean(UserAdministrationService.class);
		String password = "test-own-ui-secret";
		var account = service.create(prefix + "ownui", password, true, Set.of(Role.ADMIN));
		try {
			var session = browserLogin(account.username(), password, new MockHttpSession());
			var otherSession = browserLogin(account.username(), password, new MockHttpSession());
			var form = userForm(session, account.id(), "roles");
			mvc.perform(post(root + "/" + account.id() + "/roles").session(session).with(csrf()).header("HX-Request", "true")
					.param("nonce", (String) form.get("nonce")).param("roles", "ADMIN", "USER").param("confirmed", "true"))
					.andExpect(status().isOk()).andExpect(header().string("HX-Redirect", "/login?accountChanged"));
			assertTrue(session.isInvalid());
			mvc.perform(get(root).session(otherSession)).andExpect(redirectedUrlPattern("/login*"));
			session = browserLogin(account.username(), password, new MockHttpSession());
			form = userForm(session, account.id(), "password");
			String replacement = "test-own-ui-replacement";
			mvc.perform(post(root + "/" + account.id() + "/password").session(session).with(csrf())
					.param("nonce", (String) form.get("nonce")).param("password", replacement)
					.param("passwordConfirmation", replacement).param("confirmed", "true"))
					.andExpect(status().isSeeOther()).andExpect(redirectedUrl("/login?accountChanged"))
					.andExpect(content().string(not(containsString(replacement))));
			assertTrue(session.isInvalid());
			var updatedSession = browserLogin(account.username(), replacement, new MockHttpSession());
			mvc.perform(get(root).session(updatedSession)).andExpect(status().isOk());
			assertEquals(Set.of(Role.ADMIN, Role.USER), service.get(account.id()).roles());
			assertTrue(service.get(account.id()).enabled());
		} finally {
			service.delete(administratorId(), account.id());
		}
	}

	private java.util.Map<String, Object> userForm(MockHttpSession session, long id, String operation) throws Exception {
		return mvc.perform(get("/admin/ui/users/" + id + "/" + operation).session(session))
				.andExpect(status().isOk()).andReturn().getModelAndView().getModel();
	}

	@Test
	void testFragmentMutationsRequireCsrfAndCurrentAdministratorRegardlessOfHxHeader() throws Exception {
		String root = "/admin/ui/users";
		var service = context.getBean(UserAdministrationService.class);
		var target = service.create(prefix + "fragment", "test-fragment-password", true, Set.of(Role.ADMIN));
		var administrator = browserLogin(admin, adminPassword, new MockHttpSession());
		var form = userForm(administrator, target.id(), "roles");
		mvc.perform(post(root + "/" + target.id() + "/roles").session(administrator).header("HX-Request", "true")
				.param("nonce", (String) form.get("nonce")).param("roles", "USER").param("confirmed", "true"))
				.andExpect(status().isForbidden()).andExpect(content().string(not(containsString("<html"))));
		assertEquals(Set.of(Role.ADMIN), service.get(target.id()).roles());
		var stale = browserLogin(target.username(), "test-fragment-password", new MockHttpSession());
		service.changeRoles(administratorId(), target.id(), Set.of(Role.USER));
		mvc.perform(post(root + "/" + target.id() + "/roles").session(stale).with(csrf()).header("HX-Request", "true")
				.param("nonce", "unused").param("roles", "USER").param("confirmed", "true"))
				.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", startsWith("/login")))
				.andExpect(content().string(not(containsString("<html"))));
		assertTrue(stale.isInvalid());
		var nonAdmin = browserLogin(target.username(), "test-fragment-password", new MockHttpSession());
		mvc.perform(post(root + "/" + target.id() + "/roles").session(nonAdmin).with(csrf()).header("HX-Request", "true")
				.param("nonce", "unused").param("roles", "USER").param("confirmed", "true"))
				.andExpect(status().isForbidden()).andExpect(content().string(not(containsString("<html"))));
		mvc.perform(post(root + "/" + target.id() + "/roles").session(new MockHttpSession()).with(csrf())
				.header("HX-Request", "true").param("nonce", "unused").param("roles", "USER").param("confirmed", "true"))
				.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", startsWith("/login")));
		assertEquals(Set.of(Role.USER), service.get(target.id()).roles());
	}

	@Test
	void testAuthorizationMatrixAndJsonOnlyCsrfBoundary() throws Exception {
		String sensor = prefix + "sensor";
		String user = prefix + "user";
		create(sensor, "test-sensor-password", "SENSOR");
		create(user, "test-user-password", "USER");
		mvc.perform(post("/bme680").contentType("application/json").content("{}"))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/bme680").with(httpBasic(sensor, "incorrect")).contentType("application/json").content("{}"))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/bme680").with(httpBasic("unknown", "incorrect")).contentType("application/json").content("{}"))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/bme680").with(httpBasic(user, "test-user-password")).contentType("application/json").content("{}"))
				.andExpect(status().isForbidden());
		mvc.perform(post("/bme680").with(httpBasic(admin, adminPassword)).contentType("application/json").content("{}"))
				.andExpect(status().isForbidden());
		mvc.perform(post("/bme680").with(httpBasic(sensor, "test-sensor-password"))
						.contentType("application/json").content(measurement()))
				.andExpect(status().isOk());
		mvc.perform(get("/bme680").with(httpBasic(sensor, "test-sensor-password"))).andExpect(status().isForbidden());
		mvc.perform(post("/bme680/nested").with(httpBasic(sensor, "test-sensor-password"))
						.contentType("application/json").content(measurement()))
				.andExpect(status().isForbidden());
		mvc.perform(get("/admin/users")).andExpect(status().isUnauthorized());
		mvc.perform(get("/admin/users").with(httpBasic(user, "test-user-password"))).andExpect(status().isForbidden());
		mvc.perform(get("/admin/users").with(httpBasic(sensor, "test-sensor-password"))).andExpect(status().isForbidden());
		mvc.perform(get("/unspecified").with(httpBasic(admin, adminPassword))).andExpect(status().isForbidden());
		mvc.perform(post("/admin/users").with(httpBasic(admin, adminPassword))
						.contentType("text/plain").content("{}")).andExpect(status().isForbidden());
		mvc.perform(post("/admin/users").with(httpBasic(admin, adminPassword)).with(csrf())
						.contentType("text/plain").content("{}")).andExpect(status().isUnsupportedMediaType());
		mvc.perform(post("/admin/users").with(httpBasic(admin, adminPassword))
						.contentType("application/x-www-form-urlencoded").content("username=attacker"))
				.andExpect(status().isForbidden());
		mvc.perform(options("/admin/users").header("Origin", "https://untrusted.invalid")
						.header("Access-Control-Request-Method", "POST"))
				.andExpect(status().is4xxClientError()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
		var encoder = new WebSecurity().passwordEncoder();
		context.getBean(MqttIdentityRepository.class).save(new MqttIdentity(null, prefix + "mqtt",
				new PasswordHash(encoder.encode("test-mqtt-password")), true, Kind.SERVICE, null));
		mvc.perform(get("/admin/users").with(httpBasic(prefix + "mqtt", "test-mqtt-password")))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void testUserLifecycleTakesEffectOnTheNextBasicAuthRequestWithoutExposingCredentials(CapturedOutput output) throws Exception {
		String name = prefix + "lifecycle";
		String password = "test-lifecycle-secret";
		long id = create(name, password, "SENSOR");
		var stored = context.getBean(HttpUserRepository.class).findByUsername(name).orElseThrow();
		assertTrue(stored.passwordHash().encoded().startsWith("{bcrypt}"));
		assertFalse(stored.passwordHash().encoded().contains(password));
		mvc.perform(post("/bme680").with(httpBasic(name, password))
						.contentType("application/json").content(measurement())).andExpect(status().isOk());
		mvc.perform(put("/admin/users/" + id + "/roles").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{\"roles\":[\"USER\"]}")).andExpect(status().isOk());
		mvc.perform(post("/bme680").with(httpBasic(name, password))
						.contentType("application/json").content(measurement())).andExpect(status().isForbidden());
		mvc.perform(put("/admin/users/" + id + "/password").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{\"password\":\"test-replacement-secret\"}"))
				.andExpect(status().isNoContent());
		mvc.perform(get("/admin/users").with(httpBasic(name, password))).andExpect(status().isUnauthorized());
		mvc.perform(get("/admin/users").with(httpBasic(name, "test-replacement-secret"))).andExpect(status().isForbidden());
		mvc.perform(put("/admin/users/" + id + "/enabled").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{\"enabled\":false}")).andExpect(status().isOk());
		mvc.perform(get("/admin/users").with(httpBasic(name, "test-replacement-secret"))).andExpect(status().isUnauthorized());
		var response = mvc.perform(get("/admin/users").with(httpBasic(admin, adminPassword)))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertFalse(response.contains("password"));
		assertFalse(response.contains("{bcrypt}"));
		assertFalse(response.contains(password));
		var invalid = mvc.perform(post("/admin/users").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("""
								{"username":"invalid", "password":"secret", "enabled":true, "roles":["USER"]}
								""")).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
		assertFalse(invalid.contains("secret"));
		mvc.perform(put("/admin/users/" + id + "/enabled").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{}")).andExpect(status().isBadRequest());
		mvc.perform(post("/admin/users").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("""
								{"username":"%s", "password":"test-duplicate-secret", "enabled":true, "roles":["USER"]}
								""".formatted(name))).andExpect(status().isConflict());
		assertFalse(output.getAll().contains(password));
		assertFalse(output.getAll().contains("test-replacement-secret"));
		assertFalse(output.getAll().contains(stored.passwordHash().encoded()));
		assertFalse(output.getAll().contains(adminPassword));
	}

	@Test
	void testMqttBrowserProvisioningRotationStatusGrantsDeletionAndOneTimeSecrets() throws Exception {
		String root = "/admin/ui/mqtt-identities";
		String name = prefix + "uidevice";
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		mvc.perform(get(root).session(session)).andExpect(status().isOk())
				.andExpect(content().string(containsString("Apparaataccount toevoegen")));
		mvc.perform(get(root + "/new-device").session(session)).andExpect(status().isOk());
		mvc.perform(get(root + "/new-service").session(session)).andExpect(status().isOk());
		var preview = mvc.perform(post(root + "/prepare-device").session(session).with(csrf())
				.param("username", name).param("deviceId", name))
				.andExpect(status().isOk()).andExpect(content().string(containsString("sensors/" + name + "/measur")))
				.andReturn().getModelAndView().getModel();
		String nonce = (String) preview.get("nonce");
		var issuance = mvc.perform(post(root + "/devices").session(session).with(csrf())
				.param("username", name).param("deviceId", name).param("nonce", nonce).param("confirmed", "true"))
				.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store")))
				.andExpect(content().string(containsString("hx-ignore")))
				.andReturn();
		var issued = (IssuedMqttCredential) issuance.getModelAndView().getModel().get("issued");
		long id = issued.identity().id();
		assertTrue(issuance.getResponse().getContentAsString().contains(issued.secret()));
		assertFalse(issuance.getResponse().containsHeader("Location"));
		mvc.perform(post(root + "/devices").session(session).with(csrf()).param("username", name)
				.param("deviceId", name).param("nonce", nonce).param("confirmed", "true"))
				.andExpect(status().isConflict()).andExpect(content().string(not(containsString(issued.secret()))));
		mvc.perform(get(root + "/" + id).session(session)).andExpect(status().isOk())
				.andExpect(content().string(not(containsString(issued.secret()))));
		mvc.perform(get(root).session(session).param("q", name.toUpperCase(java.util.Locale.ROOT))
				.param("kind", "DEVICE").param("status", "enabled")).andExpect(status().isOk())
				.andExpect(content().string(containsString(name)))
				.andExpect(content().string(not(containsString(issued.identity().clientIds().getFirst()))));
		mvc.perform(get(root).session(session).header("HX-Request", "true")).andExpect(status().isOk())
				.andExpect(content().string(not(containsString("<html"))))
				.andExpect(content().string(not(containsString(issued.secret()))));
		var rotate = mvc.perform(get(root + "/" + id + "/rotate").session(session))
				.andExpect(status().isOk()).andReturn().getModelAndView().getModel();
		String rotationNonce = (String) rotate.get("nonce");
		var rotatedResult = mvc.perform(post(root + "/" + id + "/credentials").session(session).with(csrf())
				.param("nonce", rotationNonce).param("confirmed", "true"))
				.andExpect(status().isOk()).andReturn();
		var rotated = (IssuedMqttCredential) rotatedResult.getModelAndView().getModel().get("issued");
		assertNotEquals(issued.secret(), rotated.secret());
		assertEquals(issued.identity().credentialGeneration() + 1, rotated.identity().credentialGeneration());
		mvc.perform(post(root + "/" + id + "/credentials").session(session).with(csrf())
				.param("nonce", rotationNonce).param("confirmed", "true")).andExpect(status().isConflict());
		var detail = mvc.perform(get(root + "/" + id).session(session).header("HX-Request", "true"))
				.andExpect(status().isOk()).andReturn().getModelAndView().getModel();
		mvc.perform(post(root + "/" + id + "/enabled").session(session).with(csrf())
				.param("nonce", (String) detail.get("statusNonce")).param("enabled", "false").param("confirmed", "true"))
				.andExpect(status().isSeeOther()).andExpect(redirectedUrl(root + "/" + id + "?result=enabled"));
		mvc.perform(get(root + "/" + id).session(session).param("result", "enabled"))
				.andExpect(content().string(containsString("De accountstatus is bijgewerkt.")));
		var mqtt = context.getBean(MqttAdministrationService.class);
		assertFalse(mqtt.get(id).enabled());
		detail = mvc.perform(get(root + "/" + id).session(session)).andReturn().getModelAndView().getModel();
		mvc.perform(post(root + "/" + id + "/enabled").session(session).with(csrf()).header("HX-Request", "true")
				.param("nonce", (String) detail.get("statusNonce")).param("enabled", "true").param("confirmed", "true"))
				.andExpect(status().isOk()).andExpect(header().string("HX-Redirect", root + "/" + id + "?result=enabled"));
		detail = mvc.perform(get(root + "/" + id).session(session)).andReturn().getModelAndView().getModel();
		mvc.perform(post(root + "/" + id + "/grants/revoke").session(session).with(csrf())
				.param("nonce", (String) detail.get("revokeNonce")).param("grant", name + ":PUBLISH").param("confirmed", "true"))
				.andExpect(status().isSeeOther());
		assertTrue(mqtt.get(id).grants().isEmpty());
		detail = mvc.perform(get(root + "/" + id).session(session)).andReturn().getModelAndView().getModel();
		mvc.perform(post(root + "/" + id + "/grants/add").session(session).with(csrf())
				.param("nonce", (String) detail.get("grantNonce")).param("grant", name + ":PUBLISH").param("confirmed", "true"))
				.andExpect(status().isSeeOther());
		assertEquals(1, mqtt.get(id).grants().size());
		var servicePreview = mvc.perform(post(root + "/prepare-service").session(session).with(csrf())
				.param("username", prefix + "uiservice")).andExpect(status().isOk())
				.andExpect(content().string(containsString("SUBSCRIBE"))).andReturn().getModelAndView().getModel();
		var serviceResult = mvc.perform(post(root + "/services").session(session).with(csrf())
				.param("username", prefix + "uiservice").param("nonce", (String) servicePreview.get("nonce")).param("confirmed", "true"))
				.andExpect(status().isOk()).andReturn();
		var service = (IssuedMqttCredential) serviceResult.getModelAndView().getModel().get("issued");
		var deletion = mvc.perform(get(root + "/" + id + "/delete").session(session))
				.andExpect(status().isOk()).andExpect(content().string(containsString(service.identity().username())))
				.andReturn().getModelAndView().getModel();
		mvc.perform(post(root + "/" + id + "/delete").session(session).with(csrf()).param("username", name)
				.param("nonce", (String) deletion.get("nonce")).param("confirmed", "true"))
				.andExpect(status().isSeeOther()).andExpect(redirectedUrl(root + "?result=deleted"));
		mvc.perform(get(root + "/" + id).session(session)).andExpect(status().isNotFound());
		assertEquals(service.identity().credentialGeneration() + 1, mqtt.get(service.identity().id()).credentialGeneration());
		mvc.perform(get(root + "/" + service.identity().id()).session(session))
				.andExpect(content().string(not(containsString(service.secret()))))
				.andExpect(content().string(containsString(mqtt.get(service.identity().id()).clientIds().getFirst())));
		mqtt.delete(service.identity().id());
	}

	@Test
	void testBrowserAccountFormRetainsNonSecretInputAndShowsFieldErrors() throws Exception {
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		mvc.perform(post("/admin/ui/mqtt-identities/prepare-device").session(session).with(csrf())
				.param("username", prefix + "draft").param("deviceId", ""))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("value=\"" + prefix + "draft\"")))
				.andExpect(content().string(containsString("aria-invalid=\"true\"")))
				.andExpect(content().string(containsString("Er is nog geen account aangemaakt.")));
		mvc.perform(get("/admin/ui").session(session)).andExpect(status().isOk())
				.andExpect(content().string(containsString("aria-current=\"page\"")))
				.andExpect(content().string(containsString(admin)))
				.andExpect(content().string(containsString("Gebruikers en HTTP-clients beheren")));
	}

	@Test
	void testMqttBrowserFormsRequireCsrfConfirmationAndFreshNonce() throws Exception {
		String root = "/admin/ui/mqtt-identities";
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		mvc.perform(post(root + "/prepare-device").session(session).param("username", prefix).param("deviceId", prefix))
				.andExpect(status().isForbidden());
		mvc.perform(get(root).with(httpBasic(admin, adminPassword))).andExpect(status().is3xxRedirection());
		var preview = mvc.perform(post(root + "/prepare-device").session(session).with(csrf())
				.param("username", prefix + "unconfirmed").param("deviceId", prefix + "unconfirmed"))
				.andExpect(status().isOk()).andReturn().getModelAndView().getModel();
		String nonce = (String) preview.get("nonce");
		mvc.perform(post(root + "/devices").session(session).with(csrf()).param("username", prefix + "unconfirmed")
				.param("deviceId", prefix + "unconfirmed").param("nonce", nonce)).andExpect(status().isBadRequest());
		mvc.perform(post(root + "/devices").session(session).with(csrf()).param("username", prefix + "unconfirmed")
				.param("deviceId", prefix + "unconfirmed").param("nonce", nonce).param("confirmed", "true"))
				.andExpect(status().isConflict());
		assertTrue(context.getBean(MqttIdentityRepository.class).findByUsername(prefix + "unconfirmed").isEmpty());
	}

	@Test
	void testDeleteApiSelfProtectionPermanentNamesAndBasicRevocation() throws Exception {
		var service = context.getBean(UserAdministrationService.class);
		var target = service.create(prefix + "Retired", "test-retired-secret", true, Set.of(Role.ADMIN));
		mvc.perform(delete("/admin/users/" + target.id()).contentType("application/json"))
				.andExpect(status().isUnauthorized());
		mvc.perform(delete("/admin/users/" + target.id()).with(httpBasic(admin, adminPassword)))
				.andExpect(status().isForbidden());
		mvc.perform(delete("/admin/users/" + administratorId()).with(httpBasic(admin, adminPassword))
				.contentType("application/json")).andExpect(status().isConflict());
		mvc.perform(put("/admin/users/" + administratorId() + "/enabled").with(httpBasic(admin, adminPassword))
				.contentType("application/json").content("{\"enabled\":false}"))
				.andExpect(status().isConflict());
		mvc.perform(put("/admin/users/" + administratorId() + "/roles").with(httpBasic(admin, adminPassword))
				.contentType("application/json").content("{\"roles\":[\"USER\"]}")).andExpect(status().isConflict());
		mvc.perform(delete("/admin/users/" + target.id()).with(httpBasic(admin, adminPassword))
				.contentType("application/json")).andExpect(status().isNoContent());
		mvc.perform(get("/admin/users").with(httpBasic(target.username(), "test-retired-secret")))
				.andExpect(status().isUnauthorized());
		mvc.perform(delete("/admin/users/" + target.id()).with(httpBasic(admin, adminPassword))
				.contentType("application/json")).andExpect(status().isNotFound());
		mvc.perform(post("/admin/users").with(httpBasic(admin, adminPassword)).contentType("application/json")
				.content("{\"username\":\"" + target.username()
						+ "\",\"password\":\"test-replacement-secret\",\"enabled\":true,\"roles\":[\"USER\"]}"))
				.andExpect(status().isConflict());
		var differentCase = service.create(prefix + "retired", "test-original-secret", false, Set.of(Role.USER));
		service.delete(administratorId(), differentCase.id());
	}

	@Test
	void testDeleteRetainsHttpMeasurementHistoryAndRejectsNonAdmin() throws Exception {
		var service = context.getBean(UserAdministrationService.class);
		var sensor = service.create(prefix + "history", "test-history-secret", true, Set.of(Role.SENSOR));
		mvc.perform(delete("/admin/users/" + administratorId()).with(httpBasic(sensor.username(), "test-history-secret"))
				.contentType("application/json")).andExpect(status().isForbidden());
		mvc.perform(post("/bme680").with(httpBasic(sensor.username(), "test-history-secret"))
				.contentType("application/json").content(measurement().replace(prefix, sensor.username())))
				.andExpect(status().isOk());
		var measurements = context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class);
		var at = java.time.Instant.ofEpochSecond(1795478400);
		var before = measurements.find(sensor.username(), at).orElseThrow();
		var mqtt = context.getBean(MqttIdentityRepository.class);
		var identity = mqtt.save(new MqttIdentity(null, sensor.username(),
				context.getBean(HttpUserRepository.class).findById(sensor.id()).orElseThrow().passwordHash(),
				false, Kind.SERVICE, null));
		service.delete(administratorId(), sensor.id());
		assertEquals(before, measurements.find(sensor.username(), at).orElseThrow());
		assertEquals(identity, mqtt.findById(identity.id()).orElseThrow());
	}

	@Test
	void testConcurrentDeleteAgainstLockAndDemotionKeepsOneEnabledAdministrator() throws Exception {
		var service = context.getBean(UserAdministrationService.class);
		long adminId = administratorId();
		for (boolean demote : new boolean[]{false, true}) {
			var second = service.create(prefix + "race" + demote, "test-second-admin-secret", true, Set.of(Role.ADMIN));
			var start = new CountDownLatch(1);
			try (var executor = Executors.newFixedThreadPool(2)) {
				var deletion = executor.submit(() -> {
					start.await();
					try {
						service.delete(adminId, second.id());
						return true;
					} catch (UserManagementException exception) {
						assertEquals(UserManagementException.Reason.CONFLICT, exception.reason());
						return false;
					}
				});
				var mutation = executor.submit(() -> {
					start.await();
					try {
						if (demote) {
							service.changeRoles(second.id(), adminId, Set.of(Role.USER));
						} else {
							service.setEnabled(second.id(), adminId, false);
						}
						return true;
					} catch (UserManagementException exception) {
						assertEquals(UserManagementException.Reason.CONFLICT, exception.reason());
						return false;
					}
				});
				start.countDown();
				assertEquals(1, (deletion.get(15, TimeUnit.SECONDS) ? 1 : 0)
						+ (mutation.get(15, TimeUnit.SECONDS) ? 1 : 0));
				assertEquals(1, context.getBean(HttpUserRepository.class).countEnabledAdministrators());
			} finally {
				service.changeRoles(second.id(), adminId, Set.of(Role.ADMIN));
				service.setEnabled(second.id(), adminId, true);
				if (context.getBean(HttpUserRepository.class).findById(second.id()).isPresent()) {
					service.delete(adminId, second.id());
				}
			}
		}
	}

	@Test
	void testLastAdministratorCannotBeDisabledOrDemotedEvenByConcurrentMutations() throws Exception {
		var service = context.getBean(UserAdministrationService.class);
		long adminId = context.getBean(HttpUserRepository.class).findByUsername(admin).orElseThrow().id();
		mvc.perform(put("/admin/users/" + adminId + "/roles").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{\"roles\":[\"USER\"]}")).andExpect(status().isConflict());
		mvc.perform(put("/admin/users/" + adminId + "/enabled").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("{\"enabled\":false}")).andExpect(status().isConflict());
		var second = service.create(prefix + "secondadmin", "test-second-admin-secret", true, Set.of(Role.ADMIN));
		var start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> disableAtOnce(service, second.id(), adminId, start));
			var other = executor.submit(() -> disableAtOnce(service, adminId, second.id(), start));
			start.countDown();
			int successes = (first.get(15, TimeUnit.SECONDS) ? 1 : 0) + (other.get(15, TimeUnit.SECONDS) ? 1 : 0);
			assertEquals(1, successes);
			assertEquals(1, context.getBean(HttpUserRepository.class).countEnabledAdministrators());
		} finally {
			service.setEnabled(second.id(), adminId, true);
			service.setEnabled(adminId, second.id(), false);
		}
	}

	@Test
	void testRestartingWithDifferentBootstrapCredentialsDoesNotResetTheExistingAdministrator() throws Exception {
		context.close();
		openApplication("different-bootstrap-secret");
		mvc.perform(get("/admin/users").with(httpBasic(admin, adminPassword))).andExpect(status().isOk());
		mvc.perform(get("/admin/users").with(httpBasic(admin, "different-bootstrap-secret"))).andExpect(status().isUnauthorized());
		assertEquals(1, context.getBean(HttpUserRepository.class).findAll().stream()
				.filter(user -> user.username().equals(admin)).count());
	}

	@Test
	void testBrowserLoginTemplatesFragmentsLogoutAndApiSeparation() throws Exception {
		mvc.perform(get("/admin/ui")).andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrlPattern("/login*"));
		mvc.perform(get("/admin/ui").header("HX-Request", "true"))
				.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", startsWith("/login")))
				.andExpect(content().string(not(containsString("<html"))));
		mvc.perform(get("/login")).andExpect(status().isOk())
				.andExpect(content().string(containsString("name=\"_csrf\"")))
				.andExpect(content().string(containsString("type=\"hidden\"")))
				.andExpect(content().string(containsString("\"history\":\"reload\"")))
				.andExpect(header().string("Cache-Control", containsString("no-store")));
		mvc.perform(get("/admin/ui/assets/htmx.min.js")).andExpect(status().isOk())
				.andExpect(content().string(containsString("4.0.2")));
		mvc.perform(get("/admin/ui/assets/admin.js")).andExpect(status().isOk());
		mvc.perform(get("/admin/ui/assets/admin.css")).andExpect(status().isOk());
		mvc.perform(post("/admin/ui/login").param("username", admin).param("password", adminPassword))
				.andExpect(status().isForbidden());
		mvc.perform(post("/admin/ui/login").with(csrf())
						.param("username", admin).param("password", "incorrect"))
				.andExpect(redirectedUrl("/login?next=%2Fadmin%2Fui&error"));

		var before = new MockHttpSession();
		String oldId = before.getId();
		var session = browserLogin(admin, adminPassword, before);
		assertNotEquals(oldId, session.getId());
		var security = (SecurityContext) session.getAttribute(
				HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
		assertNull(((StoredUserDetails) security.getAuthentication().getPrincipal()).getPassword());
		mvc.perform(get("/admin/ui").session(session)).andExpect(status().isOk())
				.andExpect(content().string(containsString("<html")))
				.andExpect(content().string(containsString("Afmelden")))
				.andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")));
		mvc.perform(get("/admin/ui").session(session).header("HX-Request", "true"))
				.andExpect(status().isOk()).andExpect(content().string(containsString("Gebruikers en HTTP-clients")))
				.andExpect(content().string(not(containsString("<html"))))
				.andExpect(header().string("Vary", "HX-Request"));
		mvc.perform(get("/admin/users").session(session)).andExpect(status().isUnauthorized())
				.andExpect(header().doesNotExist("Location"));
		mvc.perform(post("/admin/ui/logout").session(session)).andExpect(status().isForbidden());
		mvc.perform(post("/admin/ui/logout").session(session).contentType("application/json").content("{}"))
				.andExpect(status().isForbidden());
		mvc.perform(put("/admin/ui/users/7/enabled").session(session)
						.contentType("application/json").content("{\"enabled\":false}"))
				.andExpect(status().isForbidden());
		mvc.perform(post("/admin/ui/logout").session(session).with(csrf()))
				.andExpect(redirectedUrl("/login"));
		assertTrue(session.isInvalid());
	}

	@Test
	void testBrowserUsesCurrentStatusRolesPasswordRevisionAndAccountExistence() throws Exception {
		var service = context.getBean(UserAdministrationService.class);
		var name = prefix + "browseradmin";
		var password = "test-browser-admin-secret";
		var account = service.create(name, password, true, Set.of(Role.ADMIN));
		try {
			var locked = browserLogin(name, password, new MockHttpSession());
			service.setEnabled(administratorId(), account.id(), false);
			mvc.perform(get("/admin/ui").session(locked)).andExpect(redirectedUrlPattern("/login*"));
			assertTrue(locked.isInvalid());
			service.setEnabled(administratorId(), account.id(), true);

			var lockUnlock = browserLogin(name, password, new MockHttpSession());
			service.setEnabled(administratorId(), account.id(), false);
			service.setEnabled(administratorId(), account.id(), true);
			mvc.perform(get("/admin/ui").session(lockUnlock).header("HX-Request", "true"))
					.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", startsWith("/login")));
			assertTrue(lockUnlock.isInvalid());

			var roles = browserLogin(name, password, new MockHttpSession());
			service.changeRoles(administratorId(), account.id(), Set.of(Role.USER));
			mvc.perform(get("/admin/ui").session(roles)).andExpect(redirectedUrlPattern("/login*"));
			var nonAdmin = browserLogin(name, password, new MockHttpSession());
			mvc.perform(get("/admin/ui").session(nonAdmin)).andExpect(status().isForbidden());
			mvc.perform(get("/admin/ui").session(nonAdmin).header("HX-Request", "true"))
					.andExpect(status().isForbidden()).andExpect(content().string(not(containsString("<html"))));
			service.changeRoles(administratorId(), account.id(), Set.of(Role.ADMIN));

			var reset = browserLogin(name, password, new MockHttpSession());
			service.resetPassword(account.id(), password);
			mvc.perform(get("/admin/ui").session(reset)).andExpect(redirectedUrlPattern("/login*"));
			assertTrue(reset.isInvalid());

			var deleted = browserLogin(name, password, new MockHttpSession());
			service.delete(administratorId(), account.id());
			mvc.perform(get("/admin/ui").session(deleted)).andExpect(redirectedUrlPattern("/login*"));
			assertTrue(deleted.isInvalid());
		} finally {
			if (context.getBean(HttpUserRepository.class).findById(account.id()).isPresent()) {
				service.setEnabled(administratorId(), account.id(), false);
			}
		}
	}

	private MockHttpSession browserLogin(String name, String password, MockHttpSession session) throws Exception {
		return browserLogin("/admin/ui", name, password, session);
	}

	private MockHttpSession browserLogin(String root, String name, String password, MockHttpSession session) throws Exception {
		var loggedIn = (MockHttpSession) mvc.perform(post(root + "/login").session(session).with(request -> {
					request.setRequestedSessionId(session.getId());
					request.setRequestedSessionIdValid(true);
					return request;
				}).with(csrf())
						.param("username", name).param("password", password))
				.andExpect(status().is3xxRedirection()).andReturn().getRequest().getSession(false);
		var security = (SecurityContext) loggedIn.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
		assertEquals(name, security.getAuthentication().getName());
		return loggedIn;
	}

	@Test
	void testDashboardRoleMatrixCoversFullPagesFragmentsAndUnimplementedDataPaths() throws Exception {
		var roles = java.util.List.of(Set.of(Role.USER), Set.of(Role.ADMIN), Set.of(Role.SENSOR),
				Set.of(Role.USER, Role.ADMIN), Set.of(Role.USER, Role.SENSOR), Set.of(Role.ADMIN, Role.SENSOR));
		for (int index = 0; index < roles.size(); index++) {
			String name = prefix + "dashboard" + index;
			String password = "test-dashboard-role-secret";
			dashboardAccount(name, password, roles.get(index));
			var session = browserLogin("/dashboard", name, password, new MockHttpSession());
			boolean reader = roles.get(index).contains(Role.USER);
			boolean manager = roles.get(index).contains(Role.ADMIN);
			for (boolean htmx : new boolean[]{false, true}) {
				var response = mvc.perform(get("/dashboard").session(session).header("HX-Request", Boolean.toString(htmx)))
						.andExpect(status().is(reader ? 200 : 403))
						.andExpect(header().string("Cache-Control", containsString("no-store")))
						.andExpect(header().string("Vary", "HX-Request")).andReturn().getResponse();
				assertEquals(!htmx, response.getContentAsString().contains("<html"));
				if (reader) {
					assertTrue(response.getContentAsString().contains("Dashboard"));
					assertFalse(response.getContentAsString().contains(password));
					assertFalse(response.getContentAsString().contains("{bcrypt}"));
				}
				mvc.perform(get("/dashboard/data").session(session).header("HX-Request", Boolean.toString(htmx)))
						.andExpect(status().is(reader ? 404 : 403));
				mvc.perform(get("/dashboard/sources/unknown").session(session).header("HX-Request", Boolean.toString(htmx)))
						.andExpect(status().is(reader ? 404 : 403));
				mvc.perform(get("/dashboard/sources/invalid!").session(session).header("HX-Request", Boolean.toString(htmx)))
						.andExpect(status().is(reader ? 400 : 403));
				for (String kind : List.of("history", "periods")) {
					var historical = mvc.perform(get("/dashboard/sources/unknown/" + kind).session(session)
									.header("HX-Request", Boolean.toString(htmx)))
							.andExpect(status().is(reader ? 404 : 403)).andReturn().getResponse().getContentAsString();
					assertFalse(historical.contains("<svg"));
					assertFalse(historical.contains("data-source="));
					mvc.perform(get("/dashboard/sources/invalid!/" + kind).session(session)
									.header("HX-Request", Boolean.toString(htmx)))
							.andExpect(status().is(reader ? 400 : 403));
				}
			}
			mvc.perform(get("/admin/ui").session(session)).andExpect(status().is(manager ? 200 : 403));
			if (reader) {
				String html = mvc.perform(get("/dashboard").session(session)).andReturn().getResponse().getContentAsString();
				assertEquals(manager, html.contains("href=\"/admin/ui\""));
			}
		}
		mvc.perform(get("/dashboard")).andExpect(redirectedUrlPattern("/login*"));
		mvc.perform(get("/dashboard").header("HX-Request", "true")).andExpect(status().isUnauthorized())
				.andExpect(header().string("HX-Redirect", startsWith("/login")))
				.andExpect(content().string(not(containsString("<html"))));
		for (String kind : List.of("history", "periods")) {
			mvc.perform(get("/dashboard/sources/unknown/" + kind))
					.andExpect(redirectedUrlPattern("/login*"));
			mvc.perform(get("/dashboard/sources/unknown/" + kind).header("HX-Request", "true"))
					.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", startsWith("/login")))
					.andExpect(content().string(not(containsString("<svg"))));
		}
		mvc.perform(get("/login")).andExpect(status().isOk())
				.andExpect(content().string(containsString("name=\"_csrf\"")))
				.andExpect(content().string(containsString("\"history\":\"reload\"")));
		for (String asset : java.util.List.of("admin.css", "admin.js", "htmx.min.js", "dashboard.js", "history.js")) {
			mvc.perform(get("/dashboard/assets/" + asset)).andExpect(status().isOk());
		}
	}

	@Test
	void testDashboardLoginCsrfFixationSharedLogoutAndLegacyCookieExpiry() throws Exception {
		String name = prefix + "sharedlogin";
		String password = "test-shared-browser-secret";
		dashboardAccount(name, password, Set.of(Role.USER, Role.ADMIN));
		mvc.perform(post("/dashboard/login").param("username", name).param("password", password))
				.andExpect(status().isForbidden());
		mvc.perform(post("/dashboard/login").with(csrf()).param("username", name).param("password", "incorrect"))
				.andExpect(redirectedUrl("/login?next=%2Fdashboard&error"));
		for (String root : java.util.List.of("/dashboard", "/admin/ui")) {
			var before = new MockHttpSession();
			String oldId = before.getId();
			var session = browserLogin(root, name, password, before);
			assertTrue(!oldId.equals(session.getId()), "Login must change the session ID");
			mvc.perform(get("/dashboard").session(session)).andExpect(status().isOk());
			mvc.perform(get("/admin/ui").session(session)).andExpect(status().isOk());
			mvc.perform(get(root + "/logout").session(session)).andExpect(status().is4xxClientError());
			mvc.perform(get("/dashboard").session(session)).andExpect(status().isOk());
			mvc.perform(post(root + "/logout").session(session)).andExpect(status().isForbidden());
			mvc.perform(post(root + "/logout").session(session).contentType("application/json").content("{}"))
					.andExpect(status().isForbidden());
			var response = mvc.perform(post(root + "/logout").session(session).with(csrf()))
					.andExpect(redirectedUrl("/login")).andReturn().getResponse();
			assertTrue(session.isInvalid());
			for (String path : java.util.List.of("/", "/admin/ui")) {
				assertTrue(java.util.Arrays.stream(response.getCookies()).anyMatch(cookie ->
						cookie.getName().equals("JSESSIONID") && path.equals(cookie.getPath()) && cookie.getMaxAge() == 0));
			}
			mvc.perform(get("/dashboard")).andExpect(redirectedUrlPattern("/login*"));
			mvc.perform(get("/admin/ui")).andExpect(redirectedUrlPattern("/login*"));
		}
	}

	@Test
	void testRootBrowserSessionCannotAuthenticateOrOverrideBasicApiRequests() throws Exception {
		String password = "test-dashboard-api-secret";
		var reader = dashboardAccount(prefix + "apireader", password, Set.of(Role.USER));
		var combined = dashboardAccount(prefix + "apicombined", password, Set.of(Role.USER, Role.ADMIN, Role.SENSOR));
		var sensor = dashboardAccount(prefix + "apisensor", password, Set.of(Role.SENSOR));
		var readerSession = browserLogin("/dashboard", reader.username(), password, new MockHttpSession());
		var sharedSession = browserLogin("/dashboard", combined.username(), password, new MockHttpSession());
		mvc.perform(get("/admin/users").session(sharedSession)).andExpect(status().isUnauthorized())
				.andExpect(header().doesNotExist("Location"));
		mvc.perform(get("/admin/users").session(sharedSession).with(httpBasic(admin, "incorrect")))
				.andExpect(status().isUnauthorized()).andExpect(header().doesNotExist("Location"));
		mvc.perform(get("/admin/users").session(sharedSession).with(httpBasic(sensor.username(), password)))
				.andExpect(status().isForbidden());
		mvc.perform(get("/admin/users").session(readerSession).with(httpBasic(admin, adminPassword)))
				.andExpect(status().isOk());
		mvc.perform(get("/admin/ui").session(readerSession)).andExpect(status().isForbidden());
		mvc.perform(get("/dashboard").session(readerSession)).andExpect(status().isOk());
		mvc.perform(post("/bme680").session(sharedSession).with(httpBasic(admin, adminPassword))
				.contentType("application/json").content("{}")).andExpect(status().isForbidden());
		mvc.perform(post("/bme680").session(sharedSession).with(httpBasic(sensor.username(), password))
				.contentType("application/json").content("{}")).andExpect(status().isBadRequest());
		mvc.perform(get("/dashboard").with(httpBasic(reader.username(), password)))
				.andExpect(redirectedUrlPattern("/login*"));
	}

	@Test
	void testDashboardUsesCurrentUserRoleStatusPasswordRevisionAndAccountExistence() throws Exception {
		var service = context.getBean(UserAdministrationService.class);
		String name = prefix + "dashboardlifecycle";
		String password = "test-dashboard-lifecycle-secret";
		var account = dashboardAccount(name, password, Set.of(Role.USER));
		var locked = browserLogin("/dashboard", name, password, new MockHttpSession());
		service.setEnabled(administratorId(), account.id(), false);
		service.setEnabled(administratorId(), account.id(), true);
		mvc.perform(get("/dashboard").session(locked).header("HX-Request", "true"))
				.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", startsWith("/login")));
		assertTrue(locked.isInvalid());
		var roleSession = browserLogin("/dashboard", name, password, new MockHttpSession());
		service.changeRoles(administratorId(), account.id(), Set.of(Role.ADMIN));
		mvc.perform(get("/dashboard").session(roleSession)).andExpect(redirectedUrlPattern("/login*"));
		var adminOnly = browserLogin("/dashboard", name, password, new MockHttpSession());
		mvc.perform(get("/dashboard").session(adminOnly)).andExpect(status().isForbidden());
		mvc.perform(get("/admin/ui").session(adminOnly)).andExpect(status().isOk());
		service.changeRoles(administratorId(), account.id(), Set.of(Role.USER, Role.ADMIN));
		var oldCombined = browserLogin("/dashboard", name, password, new MockHttpSession());
		service.changeRoles(administratorId(), account.id(), Set.of(Role.ADMIN));
		mvc.perform(get("/admin/ui").session(oldCombined)).andExpect(redirectedUrlPattern("/login*"));
		service.changeRoles(administratorId(), account.id(), Set.of(Role.USER));
		var reset = browserLogin("/dashboard", name, password, new MockHttpSession());
		service.resetPassword(account.id(), password);
		mvc.perform(get("/dashboard").session(reset)).andExpect(redirectedUrlPattern("/login*"));
		var deleted = browserLogin("/dashboard", name, password, new MockHttpSession());
		service.delete(administratorId(), account.id());
		mvc.perform(get("/dashboard").session(deleted)).andExpect(redirectedUrlPattern("/login*"));
		assertTrue(deleted.isInvalid());
	}

	@Test
	void testHistoricalFullAndFragmentRequestsRejectEveryRevokedSessionWithoutRevealingSourceExistence() throws Exception {
		var service = context.getBean(UserAdministrationService.class);
		String name = prefix + "historyrevision";
		String password = "test-history-revision-secret";
		var account = dashboardAccount(name, password, Set.of(Role.USER));
		for (int change = 0; change < 4; change++) {
			service.setEnabled(administratorId(), account.id(), true);
			service.changeRoles(administratorId(), account.id(), Set.of(Role.USER));
			var sessions = new ArrayList<MockHttpSession>();
			for (int index = 0; index < 4; index++) {
				sessions.add((MockHttpSession) browserLogin("/dashboard", name, password, new MockHttpSession()));
			}
			switch (change) {
				case 0 -> service.setEnabled(administratorId(), account.id(), false);
				case 1 -> service.resetPassword(account.id(), password);
				case 2 -> service.changeRoles(administratorId(), account.id(), Set.of(Role.ADMIN));
				case 3 -> service.delete(administratorId(), account.id());
				default -> throw new AssertionError("Unexpected fixture mutation");
			}
			int index = 0;
			for (String kind : List.of("history", "periods")) {
				for (boolean htmx : new boolean[]{false, true}) {
					var session = sessions.get(index++);
					var response = mvc.perform(get("/dashboard/sources/unknown/" + kind).session(session)
									.header("HX-Request", Boolean.toString(htmx)))
							.andExpect(status().is(htmx ? 401 : 302))
							.andExpect(header().string("Cache-Control", containsString("no-store"))).andReturn().getResponse();
					assertTrue(session.isInvalid());
					assertTrue(response.getHeader(htmx ? "HX-Redirect" : "Location").startsWith("/login"));
					assertFalse(response.getContentAsString().contains("<svg"));
					assertFalse(response.getContentAsString().contains("Geen meetgegevens"));
				}
			}
		}
	}

	@Test
	void testBoundedDashboardResponsesMeasureBytesAtSourcePointAndPeriodLimits() throws Exception {
		var account = dashboardAccount(prefix + "budgetviewer", "test-budget-viewer-secret", Set.of(Role.USER));
		var session = browserLogin("/dashboard", account.username(), "test-budget-viewer-secret", new MockHttpSession());
		var repository = context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class);
		var start = java.time.Instant.parse("2026-01-01T00:00:00Z");
		String source = prefix + "budget000";
		for (int index = 0; index < 25; index++) {
			repository.store(liveRow(prefix + "budget" + String.format(java.util.Locale.ROOT, "%03d", index),
					"Budget_fixture", start.minusSeconds(1), start, "20"));
		}
		for (int index = 0; index < 600; index++) {
			var time = start.plusSeconds(index * 60L);
			repository.store(liveRow(source, "Budget_fixture", time, time.plusSeconds(1), "20"));
		}
		var evidence = new java.util.LinkedHashMap<String, Object>();
		var statistics = context.getBean(jakarta.persistence.EntityManagerFactory.class)
				.unwrap(org.hibernate.SessionFactory.class).getStatistics();
		var liveReads = context.getBean(nl.tufa.poc.bme680.dashboard.application.ReadLiveMeasurements.class);
		statistics.clear();
		var coldPage = liveReads.sources(prefix + "budget");
		long coldStatements = statistics.getPrepareStatementCount();
		assertEquals(25, coldPage.readings().size());
		assertTrue(coldPage.readings().stream().allMatch(row -> row.apparentTemperature().available()));
		assertTrue(coldStatements <= 2, "Latest rows plus the existing batched IAQ reference; no apparent-temperature query");
		statistics.clear();
		liveReads.sources(prefix + "budget");
		long warmStatements = statistics.getPrepareStatementCount();
		assertEquals(1, warmStatements);
		evidence.put("apparentTemperatureQueries", java.util.Map.of("cold", coldStatements, "warm", warmStatements));
		for (boolean htmx : new boolean[]{false, true}) {
			String mode = htmx ? "fragment" : "full";
			var live = mvc.perform(get("/dashboard").param("after", prefix + "budget").session(session)
							.header("HX-Request", Boolean.toString(htmx))).andExpect(status().isOk()).andReturn();
			assertEquals(25, ((List<?>) live.getModelAndView().getModel().get("readings")).size());
			var readings = (List<?>) live.getModelAndView().getModel().get("readings");
			assertTrue(readings.stream().map(nl.tufa.poc.bme680.dashboard.infrastructure.web.LiveReadingView.class::cast)
					.allMatch(row -> row.apparentTemperature() != null && row.apparentTemperature().available()));
			evidence.put(mode + "Live", java.util.Map.of("sources", 25, "valuesPerSource", 8,
					"bytes", live.getResponse().getContentAsByteArray().length));
			for (String kind : List.of("history", "periods")) {
				var request = get("/dashboard/sources/" + source + "/" + kind).session(session)
						.param("from", start.toString()).param("to", start.plusSeconds(36000).toString())
						.header("HX-Request", Boolean.toString(htmx));
				if (kind.equals("periods")) {
					request.param("period", "minute");
				}
				var response = mvc.perform(request).andExpect(status().isOk()).andReturn();
				var view = (nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryView)
						response.getModelAndView().getModel().get("history");
				assertEquals(600, view.chart().points().size());
				assertEquals(kind.equals("periods") ? 600 : 0, view.periods().size());
				if (kind.equals("history")) {
					assertFalse(response.getResponse().getContentAsString().contains("<table"));
				} else {
					assertTrue(view.periods().stream().allMatch(period -> period.statistics().size() == 5));
				}
				evidence.put(mode + kind, java.util.Map.of("points", 600, "periods", view.periods().size(),
						"bytes", response.getResponse().getContentAsByteArray().length));
			}
			mvc.perform(get("/dashboard/sources/" + source + "/periods").session(session)
							.param("from", start.toString()).param("to", start.plusSeconds(36060).toString())
							.param("period", "minute").header("HX-Request", Boolean.toString(htmx)))
					.andExpect(status().isBadRequest()).andExpect(content().string(not(containsString("<svg"))));
		}
		var directory = java.nio.file.Path.of("target");
		java.nio.file.Files.createDirectories(directory);
		java.nio.file.Files.writeString(directory.resolve("dashboard-response-evidence.json"), json.writeValueAsString(evidence));
	}

	@Test
	void testDashboardDatabaseFailureRendersSafeErrorWithoutCachedAccess() throws Exception {
		String password = "test-dashboard-outage-secret";
		var account = dashboardAccount(prefix + "dashboardoutage", password, Set.of(Role.USER));
		var session = browserLogin("/dashboard", account.username(), password, new MockHttpSession());
		context.getBean(com.zaxxer.hikari.HikariDataSource.class).close();
		try {
			for (boolean htmx : new boolean[]{false, true}) {
				var response = mvc.perform(get("/dashboard").session(session).header("HX-Request", Boolean.toString(htmx)))
						.andExpect(status().isServiceUnavailable())
						.andExpect(header().string("Cache-Control", containsString("no-store"))).andReturn().getResponse();
				String html = response.getContentAsString();
				assertEquals(!htmx, html.contains("<html"));
				assertTrue(html.contains("Tijdelijk niet beschikbaar"));
				assertTrue(html.contains("Terug naar dashboard"));
				assertFalse(html.contains(password));
				assertFalse(html.contains("Hikari"));
				assertFalse(html.contains("SQL"));
				assertFalse(html.contains("data-live-success"));
			}
		} finally {
			context.close();
			openApplication(adminPassword);
		}
	}

	@Test
	void testHistoricalFilterErrorsPreserveEditableContextAndRecoverWithoutReturningToTheDashboard() throws Exception {
		var account = dashboardAccount(prefix + "filterrecovery", "test-filter-recovery-secret", Set.of(Role.USER));
		var session = browserLogin("/dashboard", account.username(), "test-filter-recovery-secret", new MockHttpSession());
		String source = prefix + "recover";
		var time = java.time.Instant.parse("2026-10-25T00:45:00Z");
		context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class)
				.store(liveRow(source, "Recovery_fixture", time, time, "21.125"));
		String path = "/dashboard/sources/" + source + "/periods";
		for (boolean htmx : new boolean[]{true, false}) {
			var invalid = mvc.perform(get(path).session(session).header("HX-Request", Boolean.toString(htmx))
							.param("metric", "humidity").param("period", "hour")
							.param("from", "2026-10-25T02:30:00").param("to", "2026-10-25T03:30:00+01:00"))
					.andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", containsString("no-store")))
					.andExpect(header().string("Vary", "HX-Request")).andReturn();
			var form = (nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryFilterRecovery.Form)
					invalid.getModelAndView().getModel().get("form");
			assertEquals("humidity", form.metric());
			assertEquals("hour", form.period());
			assertEquals(source, form.source());
			assertEquals("2026-10-25T02:30:00", form.from());
			assertEquals("2026-10-25T03:30:00+01:00", form.to());
			assertTrue(form.errors().containsKey("from"));
			String html = invalid.getResponse().getContentAsString();
			assertEquals(!htmx, html.contains("<html"));
			assertTrue(html.contains("id=\"filter-errors\""));
			assertTrue(html.contains("aria-invalid=\"true\""));
			assertTrue(html.contains("ISO-8601 met UTC-offset"));
			assertTrue(html.contains("Er is geen grafiek"));
			assertFalse(html.contains("<svg"));
			assertFalse(html.contains("history-chart"));
			mvc.perform(get(path).session(session).header("HX-Request", Boolean.toString(htmx))
							.param("metric", form.metric()).param("period", form.period())
							.param("from", "2026-10-25T02:30:00+02:00").param("to", form.to()))
					.andExpect(status().isOk()).andExpect(content().string(containsString("<svg")))
					.andExpect(content().string(not(containsString("id=\"filter-errors\""))));
		}
		var budget = mvc.perform(get(path).session(session).param("metric", "humidity").param("period", "minute")
						.param("from", "2026-10-25T00:00:00Z").param("to", "2026-10-26T00:00:00Z"))
				.andExpect(status().isBadRequest()).andReturn();
		var form = (nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryFilterRecovery.Form)
				budget.getModelAndView().getModel().get("form");
		assertEquals("minute", form.period());
		assertEquals("2026-10-25T00:00:00Z", form.from());
		assertEquals("2026-10-26T00:00:00Z", form.to());
		assertTrue(form.errors().get("period").contains("600"));
	}

	@Test
	void testWeatherFilterCorrectionKeepsMetricAndRawBoundsWithoutMaskingAnInvalidSelectionAsData() throws Exception {
		var account = dashboardAccount(prefix + "weatherrecovery", "test-weather-recovery-secret", Set.of(Role.USER));
		var session = browserLogin("/dashboard", account.username(), "test-weather-recovery-secret", new MockHttpSession());
		for (boolean htmx : new boolean[]{true, false}) {
			var invalid = mvc.perform(get("/dashboard/weather/history").session(session).header("HX-Request", Boolean.toString(htmx))
							.param("metric", "rh").param("from", "2026-10-25T02:30:00").param("to", "2026-10-25T03:30:00+01:00"))
					.andExpect(status().isBadRequest()).andReturn();
			var form = (nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryFilterRecovery.Form)
					invalid.getModelAndView().getModel().get("form");
			assertEquals("rh", form.metric());
			assertEquals("2026-10-25T02:30:00", form.from());
			assertEquals("2026-10-25T03:30:00+01:00", form.to());
			assertTrue(form.errors().containsKey("from"));
			assertFalse(invalid.getResponse().getContentAsString().contains("<svg"));
			mvc.perform(get("/dashboard/weather/history").session(session).header("HX-Request", Boolean.toString(htmx))
							.param("metric", form.metric()).param("from", "2026-10-25T02:30:00+02:00").param("to", form.to()))
					.andExpect(status().isOk()).andExpect(content().string(not(containsString("id=\"filter-errors\""))));
		}
	}

	@Test
	void testFilteredAccountContextSurvivesViewsAndConfirmedChangesWithoutChangingTheFilters() throws Exception {
		var session = browserLogin(admin, adminPassword, new MockHttpSession());
		for (boolean htmx : new boolean[]{true, false}) {
			String name = prefix + (htmx ? "overviewhttpjs" : "overviewhttpplain");
			var account = dashboardAccount(name, "test-overview-account-secret", Set.of(Role.SENSOR));
			String root = "/admin/ui/users";
			var list = mvc.perform(get(root).session(session).param("q", name).param("role", "SENSOR").param("status", "enabled"))
					.andExpect(status().isOk()).andReturn();
			var overview = (nl.tufa.poc.bme680.identity.infrastructure.web.AccountOverview) list.getModelAndView().getModel().get("overview");
			assertTrue(overview.active());
			assertEquals("q=" + name + "&role=SENSOR&status=enabled", overview.token());
			mvc.perform(get(root + "/" + account.id()).session(session).param("overview", overview.token()))
					.andExpect(status().isOk()).andExpect(content().string(containsString("Terug naar resultaten")));
			var edit = mvc.perform(get(root + "/" + account.id() + "/roles").session(session).param("overview", overview.token()))
					.andExpect(status().isOk()).andReturn();
			assertEquals(overview, edit.getModelAndView().getModel().get("overview"));
			String nonce = (String) edit.getModelAndView().getModel().get("nonce");
			var changed = mvc.perform(post(root + "/" + account.id() + "/roles").session(session).with(csrf())
							.header("HX-Request", Boolean.toString(htmx)).param("overview", overview.token())
							.param("nonce", nonce).param("roles", "USER").param("confirmed", "true"))
					.andReturn();
			assertEquals(htmx ? 200 : 303, changed.getResponse().getStatus());
			String location = changed.getResponse().getHeader(htmx ? "HX-Redirect" : "Location");
			assertEquals(root + "?q=" + name + "&role=SENSOR&status=enabled&result=roles", location);
			var returned = mvc.perform(get(java.net.URI.create(location)).session(session))
					.andExpect(status().isOk()).andReturn();
			var model = returned.getModelAndView().getModel();
			assertEquals(name, model.get("q"));
			assertEquals("SENSOR", model.get("role"));
			assertEquals("enabled", model.get("status"));
			assertEquals(List.of(), model.get("accounts"));
			assertTrue(model.get("notice").toString().contains("De rollen zijn bijgewerkt"));
			mvc.perform(get(root + "/" + account.id()).session(session)).andExpect(status().isOk())
					.andExpect(content().string(containsString("Terug naar gebruikers en HTTP-clients")))
					.andExpect(content().string(not(containsString("Terug naar resultaten"))));
		}
	}

	@Test
	void testCurrentNavigationIsRenderedServerSideForAllDashboardViewsAndHistoryFragments() throws Exception {
		var account = dashboardAccount(prefix + "navviewer", "test-navigation-viewer-secret", Set.of(Role.USER));
		var session = browserLogin("/dashboard", account.username(), "test-navigation-viewer-secret", new MockHttpSession());
		String source = prefix + "navsource";
		var now = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
		context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class)
				.store(liveRow(source, "Navigation_fixture", now.minusSeconds(60), now, "21.125"));
		String root = "/dashboard/sources/" + source;
		var routes = List.of(
				new String[]{"/dashboard", "Home", "page", "", ""},
				new String[]{root, "Navigation_fixture · " + source, "page", "Meetgegevens", "Actuele waarden"},
				new String[]{root + "/history", "Sensors", "location", "Meetweergave", "Historische meetgegevens"},
				new String[]{root + "/periods", "Sensors", "location", "Meetweergave", "Periodeoverzicht"},
				new String[]{"/dashboard/weather", "KNMI", "page", "KNMI-weergave", "Vernieuwen uit eigen opslag"},
				new String[]{"/dashboard/weather/history", "KNMI", "page", "KNMI-weergave", "Historische KNMI-waarnemingen"});
		for (String[] route : routes) {
			for (boolean htmx : List.of(false, true)) {
				var request = get(route[0]).session(session).header("HX-Request", Boolean.toString(htmx));
				if (route[0].endsWith("/history") || route[0].endsWith("/periods")) {
					request.param("from", now.minusSeconds(3600).toString()).param("to", now.toString());
				}
				String html = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
				if (!htmx || route[0].startsWith("/dashboard/weather")) {
					assertCurrentGroup(html, "Hoofdnavigatie", route[1], route[2]);
				} else {
					assertFalse(html.contains("aria-label=\"Hoofdnavigatie\""));
				}
				if (!route[3].isEmpty()) {
					assertCurrentGroup(html, route[3], route[4], "page");
				}
				assertFalse(html.contains(">Beheer</a>"), "USER-only navigation must not gain an administration link");
			}
		}
	}

	private void assertCurrentGroup(String html, String label, String selected, String value) {
		var navigation = java.util.regex.Pattern.compile("<nav[^>]*aria-label=\"" + java.util.regex.Pattern.quote(label)
				+ "\"[^>]*>(.*?)</nav>", java.util.regex.Pattern.DOTALL).matcher(html);
		assertTrue(navigation.find(), "Expected navigation group");
		String links = navigation.group(1);
		assertEquals(1L, java.util.regex.Pattern.compile("aria-current=\"[^\"]+\"").matcher(links).results().count());
		var current = java.util.regex.Pattern.compile("<a\\b([^>]*aria-current=\"" + value + "\"[^>]*)>\\s*"
				+ java.util.regex.Pattern.quote(selected) + "\\s*</a>").matcher(links);
		assertTrue(current.find(), "Expected current view link");
		assertTrue(current.group(1).contains("aria-current=\"" + value + "\""));
	}

	private UserSummary dashboardAccount(String name, String password, Set<Role> roles) {
		var account = context.getBean(UserAdministrationService.class).create(name, password, true, roles);
		dashboardAccounts.add(account.id());
		return account;
	}

	@Test
	void testWeatherPagesPreserveUserOnlyAccessSessionsNoStoreAndBoundedStorageOnlyRendering() throws Exception {
		var account = dashboardAccount(prefix + "weatherviewer", "test-weather-page-secret", Set.of(Role.USER));
		var user = browserLogin("/dashboard", account.username(), "test-weather-page-secret", new MockHttpSession());
		var administrator = browserLogin(admin, adminPassword, new MockHttpSession());
		String root = "/dashboard/weather";
		for (String path : List.of(root, root + "/history")) {
			mvc.perform(get(path)).andExpect(redirectedUrlPattern("/login*"));
			mvc.perform(get(path).header("HX-Request", "true")).andExpect(status().isUnauthorized());
			mvc.perform(get(path).session(administrator)).andExpect(status().isForbidden());
			mvc.perform(get(path).with(httpBasic(account.username(), "test-weather-page-secret")))
					.andExpect(redirectedUrlPattern("/login*"));
			var authorized = mvc.perform(get(path).session(user))
					.andExpect(header().string("Cache-Control", containsString("no-store")));
			if (path.endsWith("/history")) {
				String canonical = authorized.andExpect(status().isFound()).andReturn().getResponse().getRedirectedUrl();
				assertTrue(canonical.startsWith(path + "?metric=ta&from="));
				assertFalse(canonical.contains("range="));
				mvc.perform(get(java.net.URI.create(canonical)).session(user)).andExpect(status().isOk())
						.andExpect(header().string("Cache-Control", containsString("no-store")));
			} else {
				authorized.andExpect(status().isOk());
			}
		}
		var repository = context.getBean(nl.tufa.poc.bme680.weather.domain.port.WeatherRepository.class);
		var time = java.time.Instant.parse("2026-10-25T00:30:00Z");
		var row = nl.tufa.poc.bme680.dashboard.WeatherFixtures.row(time);
		var jdbc = new org.springframework.jdbc.core.JdbcTemplate(database.dataSource());
		try {
			repository.store(row.observation());
			for (boolean htmx : new boolean[]{true, false}) {
				String html = mvc.perform(get(root).session(user).header("HX-Request", Boolean.toString(htmx)))
						.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
				assertTrue(html.contains("21.12 °C"));
				assertTrue(html.contains("Verouderde waarneming"));
				assertTrue(html.contains("Import uitgeschakeld"));
				assertTrue(html.contains("Korrelsneeuw/-hagel (code 87)"));
				assertTrue(html.contains("NULL"));
				assertTrue(html.contains("parameter ontbreekt"));
				assertFalse(html.contains("data-live-view"));
				assertFalse(html.contains("api.dataplatform.knmi.nl"));
			}
			String html = mvc.perform(get(root + "/history").session(user).param("metric", "ta")
							.param("from", "2026-10-25T00:00:00Z").param("to", "2026-10-25T03:00:00Z"))
					.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
			assertTrue(html.contains("<circle"));
			assertFalse(html.contains("<polyline"));
			assertTrue(html.contains("Meetgat"));
			assertTrue(html.contains("+02:00"));
			assertTrue(html.contains("+01:00"));
			html = mvc.perform(get(root + "/history").session(user).param("metric", "pwc")
							.param("from", "2026-10-25T00:00:00Z").param("to", "2026-10-25T03:00:00Z"))
					.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
			assertTrue(html.contains("Categorietijdlijn"));
			assertFalse(html.contains("<svg"));
			mvc.perform(get(root + "/history").session(user).param("range", "7d")).andExpect(status().isBadRequest());
			mvc.perform(get(root + "/history").session(user).param("metric", "<private-weather-invalid>"))
					.andExpect(status().isBadRequest()).andExpect(content().string(not(containsString("<private-weather-invalid>"))));
			mvc.perform(get(root + "/history").session(user).param("from", "not-a-time").param("to", time.toString()))
					.andExpect(status().isBadRequest());
			mvc.perform(get("/api/measurements").session(user)).andExpect(status().isUnauthorized());
			mvc.perform(post("/dashboard/logout").session(user).with(csrf())).andExpect(status().is3xxRedirection());
			mvc.perform(get(root)).andExpect(redirectedUrlPattern("/login*"));
		} finally {
			jdbc.update("DELETE FROM weather_observation WHERE measured_at=?", java.time.LocalDateTime.ofInstant(time, java.time.ZoneOffset.UTC));
		}
	}

	@Test
	void testLiveOverviewPagesLatestByMeasurementTimeAndUsesSameRowForAllValues() throws Exception {
		var account = dashboardAccount(prefix + "liveviewer", "test-live-page-secret", Set.of(Role.USER));
		var session = browserLogin("/dashboard", account.username(), "test-live-page-secret", new MockHttpSession());
		var repository = context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class);
		var time = java.time.Instant.parse("2026-12-12T12:00:00Z");
		String first = prefix + "live000";
		for (int index = 0; index < 26; index++) {
			repository.store(liveRow(prefix + "live%03d".formatted(index), "Latest", time, time, "21.125"));
		}
		repository.store(liveRow(first, "Backlog", time.minusSeconds(10), time.plusSeconds(100), "10"));
		for (boolean htmx : new boolean[]{true, false}) {
			var page = mvc.perform(get("/dashboard").param("after", prefix + "live").session(session)
							.header("HX-Request", Boolean.toString(htmx)))
					.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store")))
					.andExpect(header().string("Vary", "HX-Request")).andReturn();
			String html = page.getResponse().getContentAsString();
			assertEquals(25, ((List<?>) page.getModelAndView().getModel().get("readings")).size());
			assertTrue(html.contains("after=" + prefix + "live024"));
			assertFalse(html.contains("id=\"source-" + prefix + "live025\""));
			assertFalse(html.contains("Backlog"));
			assertTrue(html.contains("21,12"));
			assertTrue(html.contains("kΩ"));
			assertFalse(html.contains("Laatste geslaagde dashboardverversing:"));
			assertFalse(html.contains("Live betekent opnieuw lezen"));
			assertFalse(html.contains("Benaderingen uit dezelfde temperatuur"));
			assertFalse(html.contains("ASHRAE-model:"));
			assertEquals(!htmx, html.contains("data-live-view"));
			var detail = mvc.perform(get("/dashboard/sources/" + first).session(session)
							.header("HX-Request", Boolean.toString(htmx))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
			assertTrue(detail.contains("Latest"));
			assertFalse(detail.contains("Backlog"));
			assertTrue(detail.contains("2026-12-12T12:00:00Z"));
		}
		var second = mvc.perform(get("/dashboard").param("after", prefix + "live024").session(session))
				.andExpect(status().isOk()).andReturn();
		assertTrue(second.getResponse().getContentAsString().contains(prefix + "live025"));
		mvc.perform(get("/dashboard").param("after", "z".repeat(64)).session(session))
				.andExpect(status().isOk()).andExpect(content().string(containsString("Op deze pagina zijn geen sensoren meer")))
				.andExpect(content().string(containsString("data-live-success")));
		String futureId = prefix + "future";
		var futureTime = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusSeconds(60);
		repository.store(liveRow(futureId, "Future_clock", futureTime, futureTime.minusSeconds(60), "22"));
		mvc.perform(get("/dashboard/sources/" + futureId).session(session))
				.andExpect(status().isOk()).andExpect(content().string(containsString("Klokafwijking")))
				.andExpect(content().string(containsString("begrensd op 0")));
		mvc.perform(get("/dashboard").param("after", "<private-invalid>").session(session))
				.andExpect(status().isBadRequest()).andExpect(content().string(not(containsString("<private-invalid>"))));
		mvc.perform(get("/dashboard/sources/" + first)).andExpect(redirectedUrlPattern("/login*"));
		mvc.perform(get("/dashboard/sources/" + first).header("HX-Request", "true"))
				.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", startsWith("/login")));
	}

	private nl.tufa.poc.bme680.measurement.domain.model.Measurement liveRow(String id, String label,
			java.time.Instant measuredAt, java.time.Instant receivedAt, String temperature) {
		return new nl.tufa.poc.bme680.measurement.domain.model.Measurement(id, label, measuredAt, receivedAt,
				new java.math.BigDecimal(temperature), new java.math.BigDecimal("45"),
				new java.math.BigDecimal("1013.25"), new java.math.BigDecimal("12"), new java.math.BigDecimal("3.3"));
	}

	@Test
	void testHistoricalGraphHasNoRowsWhilePeriodsKeepStatisticsAndDstOffsets() throws Exception {
		var account = dashboardAccount(prefix + "historyviewer", "test-history-page-secret", Set.of(Role.USER));
		var session = browserLogin("/dashboard", account.username(), "test-history-page-secret", new MockHttpSession());
		var repository = context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class);
		String id = prefix + "history";
		var time = java.time.Instant.parse("2026-10-25T00:30:00Z");
		for (int index = 0; index < 105; index++) {
			repository.store(liveRow(id, "History_snapshot", time.plusSeconds(index), time.plusSeconds(index + 1), "21.125"));
		}
		repository.store(liveRow(id, "Second_autumn_hour", time.plusSeconds(3600), time.plusSeconds(3601), "99"));
		String path = "/dashboard/sources/" + id;
		for (String preset : List.of("7d", "30d")) {
			String canonical = mvc.perform(get(path + "/history").session(session).param("metric", "humidity").param("range", preset))
					.andExpect(status().isFound()).andReturn().getResponse().getRedirectedUrl();
			assertTrue(canonical.startsWith(path + "/history?metric=humidity&from="));
			assertFalse(canonical.contains("range="));
			mvc.perform(get(canonical).session(session)).andExpect(status().isOk());
			String pushed = mvc.perform(get(path + "/history").session(session).header("HX-Request", "true")
							.param("metric", "humidity").param("range", preset))
					.andExpect(status().isOk()).andReturn().getResponse().getHeader("HX-Push-Url");
			assertTrue(pushed.startsWith(path + "/history?metric=humidity&from="));
			assertFalse(pushed.contains("range="));
		}
		for (boolean htmx : new boolean[]{true, false}) {
			var result = mvc.perform(get(path + "/history").session(session).header("HX-Request", Boolean.toString(htmx))
							.param("from", "2026-10-25T00:00:00Z").param("to", "2026-10-25T03:00:00Z"))
					.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store")))
					.andExpect(header().string("Vary", "HX-Request")).andReturn();
			String html = result.getResponse().getContentAsString();
			assertEquals(!htmx, html.contains("<html"));
			assertFalse(html.contains("data-live-view"));
			assertTrue(html.contains("<svg"));
			assertTrue(html.contains("21.125000"));
			assertTrue(html.contains("106 metingen"));
			assertTrue(html.contains("+02:00"));
			var view = (nl.tufa.poc.bme680.dashboard.infrastructure.web.HistoryView) result.getModelAndView().getModel().get("history");
			assertEquals(1, view.chart().lines().size()); // The isolated later point must not connect across the gap.
			assertFalse(html.contains("<table"));
			assertFalse(html.contains("history-next"));
			assertFalse(html.contains("History_snapshot"));
			assertFalse(html.contains("Verstreken tijd"));
			assertTrue(html.contains("Rapportage venster"));
			assertTrue(html.contains("Meetwaarde"));
			assertTrue(html.contains("+01:00"));
			var periods = mvc.perform(get(path + "/periods").session(session).header("HX-Request", Boolean.toString(htmx))
							.param("from", "2026-10-25T00:00:00Z").param("to", "2026-10-25T03:00:00Z").param("period", "hour"))
					.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
			assertTrue(periods.contains("Gemiddelde"));
			assertTrue(periods.contains("Aggregatie niveau"));
			assertFalse(periods.contains("Verstreken tijd"));
			assertFalse(periods.contains("Samplegemiddelde"));
			assertTrue(periods.contains("+02:00"));
			assertTrue(periods.contains("+01:00"));
			assertTrue(periods.contains("Gasweerstand"));
			assertTrue(periods.contains("Geen metingen in deze periode."));
		}
		mvc.perform(get(path + "/history").session(session).param("metric", "humidity"))
				.andExpect(status().isFound()).andExpect(redirectedUrlPattern(path + "/history?metric=humidity&from=*&to=*"));
		mvc.perform(get(path + "/history").session(session).param("from", "2026-10-26T00:00:00Z").param("to", "2026-10-27T00:00:00Z"))
				.andExpect(status().isOk()).andExpect(content().string(containsString("Geen metingen in dit rapportage venster.")));
		mvc.perform(get(path + "/history").session(session).param("metric", "humidity", "temperature"))
				.andExpect(status().isBadRequest());
		mvc.perform(get(path + "/history").session(session).param("from", "2026-10-25T02:30:00").param("to", time.toString()))
				.andExpect(status().isBadRequest());
		mvc.perform(get(path + "/periods").session(session).param("period", "minute"))
				.andExpect(status().isBadRequest()).andExpect(content().string(containsString("korter rapportage venster")));
		mvc.perform(get("/dashboard/sources/" + prefix + "unknown/history").session(session))
				.andExpect(status().isNotFound());
		mvc.perform(get(path + "/history")).andExpect(redirectedUrlPattern("/login*"));
		mvc.perform(get(path + "/periods").header("HX-Request", "true"))
				.andExpect(status().isUnauthorized()).andExpect(header().string("HX-Redirect", startsWith("/login")));
		var administrator = browserLogin(admin, adminPassword, new MockHttpSession());
		mvc.perform(get(path + "/history").session(administrator)).andExpect(status().isForbidden())
				.andExpect(content().string(not(containsString("<svg"))));
		mvc.perform(post(path + "/history").session(session).with(csrf())).andExpect(status().isForbidden());
	}

	@Test
	void testSharedLoginUsesOneConciseHeadingAndBothOldEntrancesRedirect() throws Exception {
		mvc.perform(get("/dashboard/login")).andExpect(redirectedUrl("/login?next=%2Fdashboard"));
		mvc.perform(get("/admin/ui/login")).andExpect(redirectedUrl("/login?next=%2Fadmin%2Fui"));
		mvc.perform(get("/login")).andExpect(status().isOk())
				.andExpect(content().string(containsString("<h1>Aanmelden</h1>")))
				.andExpect(content().string(not(containsString("Gebruik je HTTP-account"))))
				.andExpect(content().string(not(containsString("Alleen actieve accounts met USER"))))
				.andExpect(content().string(not(containsString("Dashboard en beheer delen"))));
		mvc.perform(get("/login")).andExpect(status().isOk())
				.andExpect(content().string(containsString("<h1>Aanmelden</h1>")))
				.andExpect(content().string(not(containsString("Gebruik je beheerdersaccount"))))
				.andExpect(content().string(not(containsString("Alleen actieve beheerders"))));
	}

	@Test
	void testCalculatedLiveValuesUseOneLatestRowAndHandleUnsupportedInputsWithoutHidingRawMeasurements() throws Exception {
		var account = dashboardAccount(prefix + "airviewer", "test-air-page-secret", Set.of(Role.USER));
		var session = browserLogin("/dashboard", account.username(), "test-air-page-secret", new MockHttpSession());
		var repository = context.getBean(nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.class);
		var time = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(600);
		String id = prefix + "derived-row";
		var row = liveRow(id, "Air_values", time, time.plusSeconds(1), "20")
				.toBuilder().humidity(new java.math.BigDecimal("50")).build();
		repository.store(row);
		repository.store(row.toBuilder().measuredAt(time.minusSeconds(1)).receivedAt(time.plusSeconds(100))
				.temperature(new java.math.BigDecimal("30")).airPressure(new java.math.BigDecimal("800")).build());
		for (boolean htmx : new boolean[]{true, false}) {
			for (String path : List.of("/dashboard?after=" + prefix + "derived", "/dashboard/sources/" + id)) {
				var result = mvc.perform(get(java.net.URI.create(path)).session(session).header("HX-Request", Boolean.toString(htmx)))
						.andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store"))).andReturn();
				var readings = (List<?>) result.getModelAndView().getModel().get("readings");
				var view = readings.stream().map(nl.tufa.poc.bme680.dashboard.infrastructure.web.LiveReadingView.class::cast)
						.filter(reading -> reading.deviceId().equals(id)).findFirst().orElseThrow();
				assertTrue(view.stale());
				assertEquals(time.toString(), view.measuredAt());
				assertEquals(9, view.calculated().size());
				assertEquals("13.78", view.calculated().get(0).value());
				assertEquals("38.55", view.calculated().get(2).value());
				assertEquals("20.94", view.calculated().get(5).value());
				assertEquals("49.42", view.calculated().get(7).value());
				String html = result.getResponse().getContentAsString();
				if (path.startsWith("/dashboard/sources/")) {
					assertTrue(html.contains("<dt>Humidex</dt>"));
					assertFalse(html.contains("Humidex (index)"));
					assertTrue(html.contains("class=\"unit\"> index</span>"));
					assertTrue(html.contains("class=\"unit\"> kJ/kg droge lucht</span>"));
					assertTrue(html.contains("g/m³"));
					assertTrue(html.contains("WBGT-schaduwschatting"));
					assertTrue(html.contains("Gecompenseerde gasweerstand"));
				} else {
					var groups = (List<?>) result.getModelAndView().getModel().get("sensorTiles");
					var tiles = groups.stream().map(nl.tufa.poc.bme680.dashboard.infrastructure.web.DashboardTileView.Group.class::cast)
							.filter(group -> group.id().equals("source-" + id)).findFirst().orElseThrow().tiles();
					assertEquals(7, tiles.size());
					assertEquals(view.calculated().get(1).value().replace('.', ','), tiles.get(5).value());
					assertEquals("/dashboard/sources/" + id, tiles.get(5).path());
					assertEquals("/dashboard/sources/" + id + "#iaq", tiles.getLast().path());
					assertFalse(html.contains("<dt>Humidex</dt>"));
					assertTrue(html.contains("Alle waarden en historie"));
				}
				assertEquals("kΩ", view.calculated().get(8).unit());
				assertEquals(nl.tufa.poc.bme680.measurement.domain.model.AirProperties.from(row).stored()
						.compensatedGasResistance().setScale(2, java.math.RoundingMode.HALF_EVEN).toPlainString(),
						view.calculated().get(8).value());
				assertFalse(html.contains("Humidex (°C)"));
				assertFalse(html.contains("test-air-page-secret"));
			}
		}
		repository.store(row.toBuilder().measuredAt(time.plusSeconds(1)).temperature(new java.math.BigDecimal("61")).build());
		mvc.perform(get("/dashboard/sources/" + id).session(session)).andExpect(status().isOk())
				.andExpect(content().string(containsString("61.00")))
				.andExpect(content().string(containsString("Niet berekenbaar")));
		assertEquals(nl.tufa.poc.bme680.measurement.MeasurementSamples.persisted(row), repository.find(id, time).orElseThrow());
	}

	private long administratorId() {
		return context.getBean(HttpUserRepository.class).findByUsername(admin).orElseThrow().id();
	}

	private static boolean disableAtOnce(UserAdministrationService service, long actorId, long id,
			CountDownLatch start) throws Exception {
		start.await();
		try {
			service.setEnabled(actorId, id, false);
			return true;
		} catch (UserManagementException exception) {
			assertEquals(UserManagementException.Reason.CONFLICT, exception.reason());
			return false;
		}
	}

	private long create(String name, String password, String role) throws Exception {
		var response = mvc.perform(post("/admin/users").with(httpBasic(admin, adminPassword))
						.contentType("application/json").content("""
								{"username":"%s", "password":"%s", "enabled":true, "roles":["%s"]}
								""".formatted(name, password, role)))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		assertFalse(response.contains("password"));
		assertFalse(response.contains(password));
		return json.readTree(response).get("id").asLong();
	}

	private void openApplication(String bootstrapPassword) throws Exception {
		int mqttPort;
		try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			mqttPort = socket.getLocalPort();
		}
		int port = mqttPort;
		context = new SpringApplicationBuilder(App.class).web(WebApplicationType.SERVLET)
				.initializers(application -> TestPropertyValues.of(database.springProperties()).and(
						"server.address=127.0.0.1", "server.port=0",
						"spring.jpa.properties.hibernate.generate_statistics=true",
						"mqtt.broker.host=127.0.0.1", "mqtt.broker.port=" + port,
						"mqtt.client-id=security-" + UUID.randomUUID(),
						"dashboard.indoor-sensor-ids=" + java.util.stream.IntStream.range(0, 25)
								.mapToObj(index -> prefix + "budget%03d".formatted(index)).collect(java.util.stream.Collectors.joining(",")),
						"camel.component.paho.broker-url=tcp://127.0.0.1:" + port,
						"BOOTSTRAP_ADMIN_USERNAME=" + admin, "BOOTSTRAP_ADMIN_PASSWORD=" + bootstrapPassword)
						.applyTo(application)).run();
		mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
	}

	private String measurement() {
		return """
				{"timestamp":1795478400,
				 "station":{"id":"%s","name":"securitytest","power":{"voltage":3.3}},
				 "measurement":{"temperature":{"value":21.5},"airPressure":{"value":1013},
				 "humidity":{"value":50},"gasResistance":{"value":100}}}
				""".formatted(prefix);
	}
}
