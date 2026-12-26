package com.krikbuzz.live.auth;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfig {
	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

	@Bean
	PasswordEncoder passwords() {
		return new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
	}

	@Bean
	ApplicationRunner bootstrap(Accounts accounts, Environment env) {
		return args -> {
			accounts.bootstrap(env.getProperty("KRIKBUZZ_ADMIN_EMAIL", ""),
					env.getProperty("KRIKBUZZ_ADMIN_PASSWORD", ""));
			accounts.purgeExpired();
		};
	}

	@Bean
	OpaqueTokenIntrospector introspector(Accounts accounts) {
		return token -> {
			var user = accounts.resolve(token);
			if (user == null) throw new BadOpaqueTokenException("Invalid session");
			String id = Long.toString(user.id());
			return new DefaultOAuth2AuthenticatedPrincipal(id, Map.of("sub", id),
					List.of(new SimpleGrantedAuthority(user.role())));
		};
	}

	@Bean
	@ConditionalOnWebApplication
	SecurityFilterChain security(HttpSecurity http, OpaqueTokenIntrospector lookup) throws Exception {
		return http
				.logout(logout -> logout.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.csrf(csrf -> csrf.ignoringRequestMatchers("/api/**"))
				.authorizeHttpRequests(auth -> auth
						.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
						.requestMatchers("/api/matches/*/predictions").hasAuthority("fan")
						.requestMatchers(HttpMethod.GET, "/**").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/auth/signup", "/api/auth/login").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/auth/logout").authenticated()
						.requestMatchers(HttpMethod.POST, "/api/matches/*/simulate").hasAuthority("admin")
						.anyRequest().denyAll())
				.oauth2ResourceServer(oauth -> oauth.opaqueToken(opaque -> opaque.introspector(lookup))
						.authenticationEntryPoint((request, response, error) -> {
							response.setHeader("WWW-Authenticate", "Bearer");
							deny(response, 401, "Authentication required");
						})
						.accessDeniedHandler((request, response, error) -> deny(response, 403, "Forbidden")))
				.build();
	}

	private static void deny(HttpServletResponse response, int status, String error) throws IOException {
		response.setStatus(status);
		response.setContentType("application/json");
		response.setHeader("Cache-Control", "no-store");
		response.getWriter().write("{\"error\":\"" + error + "\"}");
	}
}
