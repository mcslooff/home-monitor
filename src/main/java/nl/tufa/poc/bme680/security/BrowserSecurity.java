package nl.tufa.poc.bme680.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.http.HttpMethod;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.util.HttpSessionMutexListener;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyLoginCoordinator;
import nl.tufa.poc.bme680.identity.infrastructure.PasskeyRegistrationJson;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyLoginFilter;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyLoginSettings;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRegistrationSettings;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyRequestFilter;
import org.springframework.security.web.csrf.CsrfFilter;

@Configuration
public class BrowserSecurity {
	@Bean
	public HttpSessionMutexListener browserSessionMutexListener() {
		return new HttpSessionMutexListener();
	}

	@Bean
	@Order(1)
	@DependsOn("httpUserBootstrap")
	public SecurityFilterChain browserFilterChain(HttpSecurity http, UserDetailsService users, PasswordEncoder encoder,
			HttpUserRepository accounts, BrowserResponses responses, PasskeyRegistrationSettings passkeys,
			PasskeyLoginSettings loginSettings, PasskeyLoginCoordinator login, PasskeyRegistrationJson json) throws Exception {
		var provider = new DaoAuthenticationProvider(users);
		provider.setPasswordEncoder(encoder);
		http.securityMatcher("/login", "/login/webauthn", "/logout", "/admin/ui", "/admin/ui/**", "/dashboard", "/dashboard/**",
						"/account/passkeys", "/account/passkeys/**", "/webauthn/**")
				.authenticationProvider(provider)
				.authorizeHttpRequests(auth -> auth
						.requestMatchers("/login", "/logout", "/admin/ui/login", "/admin/ui/assets/**",
								"/dashboard/login", "/dashboard/assets/**").permitAll()
						.requestMatchers(HttpMethod.POST, "/webauthn/authenticate/options",
								"/webauthn/authenticate/cancel", "/login/webauthn").permitAll()
						.requestMatchers("/admin/ui", "/admin/ui/**").hasRole("ADMIN")
						.requestMatchers(HttpMethod.GET, "/dashboard", "/dashboard/**").hasRole("USER")
						.requestMatchers(HttpMethod.HEAD, "/dashboard", "/dashboard/**").hasRole("USER")
						.requestMatchers(HttpMethod.GET, "/account/passkeys", "/account/passkeys/*/label",
								"/account/passkeys/*/revoke").hasAnyRole("USER", "ADMIN")
						.requestMatchers(HttpMethod.HEAD, "/account/passkeys", "/account/passkeys/*/label",
								"/account/passkeys/*/revoke").hasAnyRole("USER", "ADMIN")
						.requestMatchers(HttpMethod.POST, "/account/passkeys/reauthenticate", "/account/passkeys/cancel",
								"/account/passkeys/confirm", "/account/passkeys/*/label", "/account/passkeys/*/revoke",
								"/webauthn/register/options", "/webauthn/register").hasAnyRole("USER", "ADMIN")
						.anyRequest().denyAll())
				.csrf(Customizer.withDefaults())
				.requestCache(cache -> cache.requestCache(new NullRequestCache()))
				.formLogin(form -> form.loginPage("/login")
						.loginProcessingUrl("/login")
						.withObjectPostProcessor(new ObjectPostProcessor<UsernamePasswordAuthenticationFilter>() {
							@Override
							public <O extends UsernamePasswordAuthenticationFilter> O postProcess(O filter) {
								filter.setRequiresAuthenticationRequestMatcher(request -> isPost(request, "/login"));
								return filter;
							}
						})
						.successHandler((request, response, authentication) -> {
							PasskeyRequestFilter.resetSession(request.getSession(false));
							BrowserLoginFeedback.clear(request);
							response.sendRedirect(request.getContextPath() + BrowserNavigation.landing(
									authentication, BrowserNavigation.loginTarget(request)));
						})
						.failureHandler((request, response, failure) -> {
							PasskeyRequestFilter.resetSession(request.getSession(false));
							if (failure instanceof InternalAuthenticationServiceException) {
								BrowserLoginFeedback.clear(request);
								responses.error(request, response, 503, "Aanmelden is tijdelijk niet beschikbaar.");
							} else {
								BrowserLoginFeedback.rememberUsername(request);
								String url = BrowserNavigation.loginUrl(request, BrowserNavigation.loginTarget(request));
								response.sendRedirect(url + (url.contains("?") ? "&" : "?") + "error");
							}
						}))
				.logout(logout -> logout.logoutUrl("/logout").logoutRequestMatcher(request -> isPost(request, "/logout"))
						.invalidateHttpSession(true).clearAuthentication(true)
						.addLogoutHandler((request, response, authentication) -> {
							BrowserSessionCookies.expireRoot(request, response);
						})
						.logoutSuccessHandler((request, response, authentication) -> responses.login(request, response, false)))
				.sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint((request, response, failure) -> responses.login(request, response))
						.accessDeniedHandler((request, response, failure) -> {
							String message = BrowserResponses.uiRoot(request).equals("/dashboard")
									? "Alleen een actief account met de rol USER mag het dashboard gebruiken."
									: "Alleen een actieve ADMIN mag deze pagina gebruiken.";
							if (failure instanceof CsrfException) {
								message = "Het formulier is verlopen of ongeldig. Open de pagina opnieuw.";
							}
							responses.error(request, response, 403, message);
						}))
				.headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(
						"default-src 'self'; script-src 'self'; style-src 'self'; object-src 'none'; "
								+ "base-uri 'none'; form-action 'self'; frame-ancestors 'none'")))
				.addFilterBefore(new BrowserSessionCookies(), SecurityContextHolderFilter.class)
				.addFilterBefore(new PasskeyRequestFilter(passkeys, loginSettings), CsrfFilter.class)
				.addFilterBefore(new BrowserSessionFilter(accounts, responses), AuthorizationFilter.class)
				.with(new PasskeyLoginConfigurer(login, json), Customizer.withDefaults());
		return http.build();
	}

	/** Configure after the standard session/CSRF configurers, sharing their exact objects. */
	@RequiredArgsConstructor
	private static final class PasskeyLoginConfigurer extends AbstractHttpConfigurer<PasskeyLoginConfigurer, HttpSecurity> {
		private final PasskeyLoginCoordinator login;
		private final PasskeyRegistrationJson json;

		@Override
		public void configure(HttpSecurity http) {
			var filter = new PasskeyLoginFilter(login, json);
			filter.setAuthenticationManager(http.getSharedObject(AuthenticationManager.class));
			filter.setSessionAuthenticationStrategy(java.util.Objects.requireNonNull(
					http.getSharedObject(SessionAuthenticationStrategy.class)));
			filter.setSecurityContextRepository(java.util.Objects.requireNonNull(
					http.getSharedObject(SecurityContextRepository.class)));
			http.addFilterAfter(postProcess(filter), UsernamePasswordAuthenticationFilter.class);
		}
	}

	private static boolean isPost(HttpServletRequest request, String operation) {
		String path = BrowserResponses.path(request);
		return "POST".equals(request.getMethod())
				&& (path.equals(operation) || path.equals("/admin/ui" + operation) || path.equals("/dashboard" + operation));
	}
}
