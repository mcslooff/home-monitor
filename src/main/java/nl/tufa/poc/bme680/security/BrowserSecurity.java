package nl.tufa.poc.bme680.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.savedrequest.NullRequestCache;

import jakarta.servlet.http.Cookie;
import nl.tufa.poc.bme680.identity.domain.port.HttpUserRepository;

@Configuration
public class BrowserSecurity {
	@Bean
	@Order(1)
	@DependsOn("httpUserBootstrap")
	public SecurityFilterChain browserFilterChain(HttpSecurity http, UserDetailsService users, PasswordEncoder encoder,
			HttpUserRepository accounts, BrowserResponses responses) throws Exception {
		var provider = new DaoAuthenticationProvider(users);
		provider.setPasswordEncoder(encoder);
		http.securityMatcher("/admin/ui", "/admin/ui/**")
				.authenticationProvider(provider)
				.authorizeHttpRequests(auth -> auth
						.requestMatchers("/admin/ui/login", "/admin/ui/assets/**").permitAll()
						.anyRequest().hasRole("ADMIN"))
				.csrf(Customizer.withDefaults())
				.requestCache(cache -> cache.requestCache(new NullRequestCache()))
				.formLogin(form -> form.loginPage("/admin/ui/login")
						.loginProcessingUrl("/admin/ui/login").defaultSuccessUrl("/admin/ui", true)
						.failureHandler((request, response, failure) -> {
							if (failure instanceof InternalAuthenticationServiceException) {
								responses.error(request, response, 503, "Aanmelden is tijdelijk niet beschikbaar.");
							} else {
								response.sendRedirect(request.getContextPath() + "/admin/ui/login?error");
							}
						}))
				.logout(logout -> logout.logoutUrl("/admin/ui/logout")
						.invalidateHttpSession(true).clearAuthentication(true)
						.addLogoutHandler((request, response, authentication) -> {
							var cookie = new Cookie("JSESSIONID", "");
							cookie.setPath(request.getContextPath() + "/admin/ui");
							cookie.setMaxAge(0);
							cookie.setHttpOnly(true);
							cookie.setSecure(request.isSecure());
							response.addCookie(cookie);
						})
						.logoutSuccessHandler((request, response, authentication) -> responses.login(request, response)))
				.sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint((request, response, failure) -> responses.login(request, response))
						.accessDeniedHandler((request, response, failure) ->
								responses.error(request, response, 403, "Alleen een actieve ADMIN mag deze pagina gebruiken.")))
				.headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(
						"default-src 'self'; script-src 'self'; style-src 'self'; object-src 'none'; "
								+ "base-uri 'none'; form-action 'self'; frame-ancestors 'none'")))
				.addFilterBefore(new BrowserSessionFilter(accounts, responses), AuthorizationFilter.class);
		return http.build();
	}
}
