package nl.tufa.poc.bme680.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import nl.tufa.poc.bme680.identity.application.IssuedMqttCredential;
import nl.tufa.poc.bme680.identity.application.MqttAdministrationService;
import nl.tufa.poc.bme680.identity.application.MqttManagementException;
import nl.tufa.poc.bme680.identity.application.port.MqttAdministrationTransaction;
import nl.tufa.poc.bme680.identity.application.port.PasswordHasher;
import nl.tufa.poc.bme680.identity.application.port.MqttSessionBarrier;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant;
import nl.tufa.poc.bme680.identity.domain.model.MqttGrant.Permission;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity;
import nl.tufa.poc.bme680.identity.domain.model.MqttIdentity.Kind;
import nl.tufa.poc.bme680.identity.domain.model.PasswordHash;
import nl.tufa.poc.bme680.identity.domain.port.MqttIdentityRepository;
import nl.tufa.poc.bme680.identity.infrastructure.SecureMqttSecretGenerator;
import nl.tufa.poc.bme680.security.WebSecurity;

class MqttAdministrationServiceTest {
	private final MqttIdentityRepository identities = mock(MqttIdentityRepository.class);
	private final PasswordHasher passwords = mock(PasswordHasher.class);
	private final MqttSessionBarrier sessions = mock(MqttSessionBarrier.class);
	private static final String SECRET = "A".repeat(43);
	private PasswordHash hash;

	@BeforeEach
	void configure() {
		hash = new PasswordHash(new WebSecurity().passwordEncoder().encode("test-only-secret"));
		when(passwords.hash(SECRET)).thenReturn(hash);
		when(sessions.withDisconnectedSessions(any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
		when(identities.save(any())).thenAnswer(call -> {
			MqttIdentity identity = call.getArgument(0);
			return new MqttIdentity(identity.id() == null ? 7L : identity.id(), identity.username(), identity.passwordHash(),
					identity.enabled(), identity.kind(), identity.deviceId(), identity.credentialGeneration());
		});
	}

	@Test
	void testAdvisoryUiChoicesFollowExactGrantPolicyAndProvisioningDefaultsWithoutWriting() {
		var device = new MqttIdentity(1L, "device", hash, false, Kind.DEVICE, "room");
		var service = new MqttIdentity(2L, "service", hash, true, Kind.SERVICE, null);
		when(identities.findAll()).thenReturn(List.of(device, service));
		when(identities.findById(1L)).thenReturn(Optional.of(device));
		when(identities.findById(2L)).thenReturn(Optional.of(service));
		when(identities.findByDeviceId("room")).thenReturn(Optional.of(device));
		var disabledProducer = service(Optional.empty());
		assertEquals(List.of(Permission.PUBLISH), disabledProducer.grantOptions(1).stream().map(option -> option.permission()).toList());
		assertEquals(List.of(Permission.SUBSCRIBE), disabledProducer.grantOptions(2).stream().map(option -> option.permission()).toList());
		assertEquals("sensors/room/measur", disabledProducer.previewDeviceGrant("room").topic());
		assertEquals(List.of(Permission.SUBSCRIBE), disabledProducer.previewServiceGrants().stream().map(option -> option.permission()).toList());
		assertEquals(2, service(Optional.of("sensors/room/measur")).grantOptions(2).size());
		assertEquals(2, service(Optional.of("sensors/room/measur")).previewServiceGrants().size());
		verify(identities, never()).save(any());
		verify(identities, never()).addGrant(any());
	}

	@Test
	void testSecretGeneratorUses256BitsAndIssuedCredentialDiagnosticsAreRedacted() {
		var generator = new SecureMqttSecretGenerator();
		String first = generator.generate();
		assertEquals(43, first.length());
		assertEquals(32, Base64.getUrlDecoder().decode(first).length);
		assertNotEquals(first, generator.generate());
		var issued = new IssuedMqttCredential(null, first);
		assertFalse(issued.toString().contains(first));
	}

	@Test
	void testRejectsTopicEscapesBeforeAccessingStorage() {
		for (String invalid : List.of("room/other", "+", "#", "$SYS", "..", "x".repeat(65))) {
			assertThrows(MqttManagementException.class, () -> service(Optional.empty()).createDevice("sensor", invalid));
		}
		verifyNoInteractions(identities);
	}

	@Test
	void testProducerOptInGrantsExactlyOnePublishTopicAndRequiresAProvisionedDevice() {
		var device = new MqttIdentity(1L, "sensor", hash, true, Kind.DEVICE, "room");
		when(identities.findByDeviceId("room")).thenReturn(Optional.of(device));
		when(identities.findAll()).thenReturn(List.of(device));
		service(Optional.of("sensors/room/measur")).createService("backend");
		var grants = ArgumentCaptor.forClass(MqttGrant.class);
		verify(identities, org.mockito.Mockito.times(2)).addGrant(grants.capture());
		assertEquals(List.of(
				new MqttGrant(7, "sensors/room/measur", Permission.SUBSCRIBE),
				new MqttGrant(7, "sensors/room/measur", Permission.PUBLISH)), grants.getAllValues());
	}

	@Test
	void testMisconfiguredOrUnprovisionedPublisherTopicCannotCreateAnAccount() {
		assertThrows(MqttManagementException.class, () ->
				service(Optional.of("sensors/+/measur")).createService("backend"));
		assertThrows(MqttManagementException.class, () ->
				service(Optional.of("sensors/missing/measur")).createService("backend"));
		verify(identities, never()).save(any());
	}

	@Test
	void testReservedNamesDeviceIdsAndExistingHistoryCannotBeProvisioned() {
		when(identities.isUsernameReserved("retired")).thenReturn(true);
		assertThrows(MqttManagementException.class, () -> service(Optional.empty()).createService("retired"));
		assertThrows(MqttManagementException.class, () -> service(Optional.empty()).createDevice("retired", "new"));
		when(identities.isDeviceIdReserved("old")).thenReturn(true);
		assertThrows(MqttManagementException.class, () -> service(Optional.empty()).createDevice("new", "old"));
		when(identities.hasDeviceHistory("httpOnly")).thenReturn(true);
		assertThrows(MqttManagementException.class, () -> service(Optional.empty()).createDevice("new", "httpOnly"));
		verify(identities, never()).save(any());
	}

	@Test
	void testGrantMatrixIsPolicyOnlyAndCannotBroadenDeviceOrServicePermissions() {
		var device = new MqttIdentity(1L, "sensor", hash, true, Kind.DEVICE, "room");
		var other = new MqttIdentity(3L, "other", hash, true, Kind.DEVICE, "other");
		var backend = new MqttIdentity(2L, "backend", hash, true, Kind.SERVICE, null);
		when(identities.findById(1L)).thenReturn(Optional.of(device));
		when(identities.findById(2L)).thenReturn(Optional.of(backend));
		when(identities.findByDeviceId("room")).thenReturn(Optional.of(device));
		when(identities.findByDeviceId("other")).thenReturn(Optional.of(other));
		var administration = service(Optional.empty());
		assertThrows(MqttManagementException.class, () -> administration.grant(1L, "other", Permission.PUBLISH));
		assertThrows(MqttManagementException.class, () -> administration.grant(1L, "room", Permission.SUBSCRIBE));
		assertThrows(MqttManagementException.class, () -> administration.revoke(1L, "room", Permission.SUBSCRIBE));
		assertThrows(MqttManagementException.class, () -> administration.grant(2L, "room", Permission.PUBLISH));
		assertThrows(MqttManagementException.class, () -> administration.grant(2L, "missing", Permission.SUBSCRIBE));
		for (String invalid : List.of("+", "#", "$SYS", "room/other")) {
			assertThrows(MqttManagementException.class, () -> administration.grant(2L, invalid, Permission.SUBSCRIBE));
		}
		assertThrows(MqttManagementException.class, () -> administration.grant(2L, "room", null));
		verify(identities, never()).addGrant(any());
		verifyNoInteractions(sessions);
	}

	@Test
	void testServicePublishGrantRequiresExactlyTheOptedInProvisionedTopic() {
		var device = new MqttIdentity(1L, "sensor", hash, true, Kind.DEVICE, "room");
		var other = new MqttIdentity(3L, "other", hash, true, Kind.DEVICE, "other");
		var backend = new MqttIdentity(2L, "backend", hash, true, Kind.SERVICE, null);
		when(identities.findById(2L)).thenReturn(Optional.of(backend));
		when(identities.findByDeviceId("room")).thenReturn(Optional.of(device));
		when(identities.findByDeviceId("other")).thenReturn(Optional.of(other));
		var administration = service(Optional.of("sensors/room/measur"));
		administration.grant(2L, "room", Permission.PUBLISH);
		verify(identities).addGrant(new MqttGrant(2L, "sensors/room/measur", Permission.PUBLISH));
		assertThrows(MqttManagementException.class, () -> administration.grant(2L, "other", Permission.PUBLISH));
		verifyNoInteractions(sessions);
	}

	@Test
	void testAllowedGrantAddIsIdempotentAndDoesNotDisconnectOrChangeGeneration() {
		var device = new MqttIdentity(1L, "sensor", hash, false, Kind.DEVICE, "room");
		when(identities.findById(1L)).thenReturn(Optional.of(device));
		when(identities.findByDeviceId("room")).thenReturn(Optional.of(device));
		when(identities.findGrants(1L)).thenReturn(List.of(new MqttGrant(1L, "sensors/room/measur", Permission.PUBLISH)));
		var result = service(Optional.empty()).grant(1L, "room", Permission.PUBLISH);
		assertFalse(result.enabled());
		assertEquals(1, result.credentialGeneration());
		verify(identities, never()).addGrant(any());
		verify(identities, never()).save(any());
		verifyNoInteractions(sessions);
	}

	@Test
	void testRevocationFencesDisabledServiceAndAllowsCleanupAfterProducerOptOut() {
		var device = new MqttIdentity(1L, "sensor", hash, true, Kind.DEVICE, "room");
		var backend = new MqttIdentity(2L, "backend", hash, false, Kind.SERVICE, null, 4);
		var grant = new MqttGrant(2L, "sensors/room/measur", Permission.PUBLISH);
		when(identities.findById(2L)).thenReturn(Optional.of(backend));
		when(identities.findByDeviceId("room")).thenReturn(Optional.of(device));
		when(identities.findGrants(2L)).thenReturn(List.of(grant));
		var result = service(Optional.empty()).revoke(2L, "room", Permission.PUBLISH);
		assertFalse(result.enabled());
		assertEquals(5, result.credentialGeneration());
		verify(identities).removeGrant(grant);
		verify(sessions).withDisconnectedSessions(any());
	}

	@Test
	void testAbsentAllowedRevokeKeepsGenerationButStillUsesRecoveryBarrier() {
		var device = new MqttIdentity(1L, "sensor", hash, true, Kind.DEVICE, "room", 4);
		when(identities.findById(1L)).thenReturn(Optional.of(device));
		when(identities.findByDeviceId("room")).thenReturn(Optional.of(device));
		var result = service(Optional.empty()).revoke(1L, "room", Permission.PUBLISH);
		assertEquals(4, result.credentialGeneration());
		verify(identities, never()).removeGrant(any());
		verify(identities, never()).save(any());
		verify(sessions).withDisconnectedSessions(any());
	}

	@Test
	void testDeviceDeletionCleansBothServicePermissionsAndFencesEachAffectedServiceOnce() {
		var device = new MqttIdentity(1L, "sensor", hash, true, Kind.DEVICE, "room");
		var backend = new MqttIdentity(2L, "backend", hash, false, Kind.SERVICE, null, 4);
		var unaffected = new MqttIdentity(3L, "unaffected", hash, true, Kind.SERVICE, null, 8);
		var publish = new MqttGrant(2L, "sensors/room/measur", Permission.PUBLISH);
		var subscribe = new MqttGrant(2L, "sensors/room/measur", Permission.SUBSCRIBE);
		when(identities.findById(1L)).thenReturn(Optional.of(device));
		when(identities.findAll()).thenReturn(List.of(device, backend, unaffected));
		when(identities.findGrants(2L)).thenReturn(List.of(publish, subscribe));
		var result = service(Optional.empty()).delete(1L);
		assertEquals(1L, result.deletedId());
		assertEquals(1, result.affectedIdentities().size());
		assertEquals(5, result.affectedIdentities().getFirst().credentialGeneration());
		assertFalse(result.affectedIdentities().getFirst().enabled());
		assertFalse(result.toString().contains(hash.encoded()));
		verify(identities).removeGrant(publish);
		verify(identities).removeGrant(subscribe);
		verify(identities).reserveDeletedIdentity("sensor", "room");
		verify(identities).deleteIdentity(1L);
		var updated = ArgumentCaptor.forClass(MqttIdentity.class);
		verify(identities).save(updated.capture());
		assertEquals(2L, updated.getValue().id());
		assertTrue(updated.getValue().passwordHash().equals(hash));
		verify(sessions).withDisconnectedSessions(any());
	}

	private MqttAdministrationService service(Optional<String> producerTopic) {
		return new MqttAdministrationService(identities, passwords, () -> SECRET,
				new MqttAdministrationTransaction() {
					@Override
					public <T> T execute(Supplier<T> work) {
						return work.get();
					}
				}, producerTopic, sessions);
	}
}
