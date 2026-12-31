package nl.tufa.poc.bme680.remeha.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import nl.tufa.poc.bme680.remeha.application.RemehaAuthentication;

class RemehaAdminViewTest {
	private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");

	@Test
	void testFirstSetupAndSeparateConsentHaveDifferentPrimaryActions() {
		var first = view(false, false, false, false, Instant.EPOCH, "");
		assertEquals("Nog niet gekoppeld", first.title());
		assertTrue(first.credentialsPrimary());
		assertFalse(first.canEnable());
		var ready = view(true, false, false, false, NOW.plusSeconds(60), "validate");
		assertEquals("Klaar voor uitlezen", ready.title());
		assertTrue(ready.canEnable(), "Successful validation cooldown must not prevent separate consent");
		assertFalse(ready.canValidate());
		assertFalse(ready.credentialsOpen());
	}

	@Test
	void testWorkingMeansConsentNotHealthAndKeepsReplacementCollapsed() {
		var working = view(true, true, false, false, Instant.EPOCH, "");
		assertEquals("Uitlezen ingeschakeld", working.title());
		assertTrue(working.explanation().contains("niet"));
		assertTrue(working.disablePrimary());
		assertFalse(working.credentialsPrimary());
		assertFalse(working.credentialsOpen());
		assertFalse(working.settingsOpen());
	}

	@Test
	void testBlockedStatusShowsRecoveryButNeverOffersEnable() {
		var blocked = view(true, false, true, false, NOW.plusSeconds(30), "");
		assertEquals("Opnieuw aanmelden nodig", blocked.title());
		assertTrue(blocked.credentialsOpen());
		assertFalse(blocked.canEnable());
		assertFalse(blocked.canValidate());
		assertTrue(blocked.waiting());
	}

	@Test
	void testOperationTakesPrecedenceOverPessimisticRefreshBlockAndKeepsDisableVisible() {
		for (boolean configured : new boolean[]{true, false}) {
			var busy = view(configured, false, true, true, NOW.plusSeconds(30), "");
			assertEquals("Aanmelden of vernieuwen bezig", busy.title());
			assertFalse(busy.credentialsOpen());
			assertFalse(busy.canValidate());
			assertFalse(busy.canEnable());
			assertTrue(busy.disablePrimary());
		}
	}

	@Test
	void testFailureReopensMaintenanceWithoutChangingConsentOrTreatingHistoricFailureAsHealth() {
		var failed = view(true, true, false, false, NOW.plusSeconds(30), "AUTHENTICATION");
		assertEquals("Uitlezen ingeschakeld", failed.title());
		assertTrue(failed.credentialsOpen());
		assertTrue(failed.disablePrimary());
		assertFalse(failed.canValidate());
		assertTrue(view(true, true, false, false, Instant.EPOCH, "KEY").keyHelp());
		assertTrue(view(true, true, false, false, Instant.EPOCH, "INPUT").settingsOpen());
		assertFalse(view(true, true, false, false, Instant.EPOCH, "untrusted").credentialsOpen());
	}

	private RemehaAdminView view(boolean configured, boolean enabled, boolean blocked, boolean busy, Instant next, String result) {
		return RemehaAdminView.of(new RemehaAuthentication.Status(7, configured, enabled, blocked, next, NOW, null, busy), NOW, result);
	}
}
