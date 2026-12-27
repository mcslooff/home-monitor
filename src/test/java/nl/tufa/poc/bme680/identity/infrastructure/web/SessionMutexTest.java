package nl.tufa.poc.bme680.identity.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.util.WebUtils;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationCoordinator;
import nl.tufa.poc.bme680.security.BrowserSecurity;

class SessionMutexTest {
	@Test
	void testListenerOwnsDistinctMutexesForSessionLifetime() {
		var listener = new BrowserSecurity().browserSessionMutexListener();
		var first = new MockHttpSession();
		var second = new MockHttpSession();
		listener.sessionCreated(new HttpSessionEvent(first));
		listener.sessionCreated(new HttpSessionEvent(second));
		assertNotSame(first, WebUtils.getSessionMutex(first));
		assertNotSame(WebUtils.getSessionMutex(first), WebUtils.getSessionMutex(second));
		listener.sessionDestroyed(new HttpSessionEvent(first));
		assertNull(first.getAttribute(WebUtils.SESSION_MUTEX_ATTRIBUTE));
		assertNotSame(second, WebUtils.getSessionMutex(second));
	}

	@Test
	void testDifferentSessionFacadesShareOneStateUnderConcurrentInitialization() throws Exception {
		var session = new MockHttpSession();
		var listener = new BrowserSecurity().browserSessionMutexListener();
		listener.sessionCreated(new HttpSessionEvent(session));
		var registration = mock(PasskeyRegistrationCoordinator.class);
		var login = mock(PasskeyLoginCoordinator.class);
		var nonces = new AdminFormNonces();
		var start = new CountDownLatch(1);
		var futures = new ArrayList<Future<States>>();
		try (var pool = Executors.newFixedThreadPool(8)) {
			for (int index = 0; index < 24; index++) {
				var facade = facade(session);
				assertNotSame(session, facade);
				assertSame(WebUtils.getSessionMutex(session), WebUtils.getSessionMutex(facade));
				assertNotSame(facade, WebUtils.getSessionMutex(facade));
				futures.add(pool.submit(() -> {
					if (!start.await(5, TimeUnit.SECONDS)) {
						throw new IllegalStateException("Start timed out");
					}
					return new States(PasskeyBrowserState.get(facade, registration),
							PasskeyLoginState.get(facade, login), nonces.issue(facade, "fixture"));
				}));
			}
			start.countDown();
			var first = futures.getFirst().get(10, TimeUnit.SECONDS);
			for (var future : futures) {
				var state = future.get(10, TimeUnit.SECONDS);
				assertSame(first.registration(), state.registration());
				assertSame(first.login(), state.login());
				nonces.consume(facade(session), state.token(), "fixture");
				assertThrows(AdminFormNonces.ExpiredFormException.class,
						() -> nonces.consume(facade(session), state.token(), "fixture"));
			}
		}
		session.invalidate();
	}

	private static HttpSession facade(HttpSession session) {
		return (HttpSession) Proxy.newProxyInstance(HttpSession.class.getClassLoader(), new Class<?>[]{HttpSession.class},
				(proxy, method, arguments) -> method.invoke(session, arguments));
	}

	private record States(PasskeyBrowserState registration, PasskeyLoginState login, String token) { }
}
