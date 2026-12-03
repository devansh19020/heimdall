package in.devansh.heimdall.management.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

import in.devansh.heimdall.management.controller.JwksController;
import in.devansh.heimdall.management.security.ActiveUserTokenValidator;
import in.devansh.heimdall.management.security.TokenSubjectService;

@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class SecurityConfig {

    static final String[] OPERATIONS_ENDPOINTS = {
            "/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus"};

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                // JSON only: nothing here should ever render as a page or be framed.
                .headers(headers -> headers.contentSecurityPolicy(csp ->
                        csp.policyDirectives(CorsConfig.API_CONTENT_SECURITY_POLICY)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/health", "/api/auth/login", JwksController.PATH).permitAll()
                        // Only served on the private metrics port (management.server.port).
                        .requestMatchers(OPERATIONS_ENDPOINTS).permitAll()
                        .requestMatchers("/api/platform/**").hasRole("PLATFORM_ADMIN")
                        .requestMatchers("/api/tenant/**").hasRole("TENANT_ADMIN")
                        .requestMatchers("/api/gateway/**").hasRole("GATEWAY_SERVICE")
                        .anyRequest().authenticated()
                )
                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(jwtAuthenticationConverter())));

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public JwtKeys jwtKeys(JwtProperties jwtProperties) {
        return JwtKeys.load(jwtProperties.getPrivateKey(), jwtProperties.getPreviousPublicKeys());
    }

    @Bean
    public JwtEncoder jwtEncoder(JwtKeys jwtKeys) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<SecurityContext>(new JWKSet(jwtKeys.getSigningKey())));
    }

    @Bean
    public JwtDecoder jwtDecoder(JwtProperties jwtProperties, JwtKeys jwtKeys, TokenSubjectService tokenSubjectService) {
        // RS256 only: a token whose header names another algorithm (HS256 keyed with the public
        // key, or "none") is rejected before its signature is even looked at.
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSource(new ImmutableJWKSet<SecurityContext>(jwtKeys.getPublicKeys()))
                .jwsAlgorithm(SignatureAlgorithm.RS256).build();

        OAuth2TokenValidator<Jwt> expiryRequired =
                new JwtClaimValidator<Instant>(JwtClaimNames.EXP, exp -> exp != null);

        OAuth2TokenValidator<Jwt> audience = new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                aud -> aud != null && aud.contains(jwtProperties.getAudience()));

        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(
                JwtValidators.createDefaultWithIssuer(jwtProperties.getIssuer()),
                expiryRequired,
                audience,
                new ActiveUserTokenValidator(tokenSubjectService)));

        return decoder;
    }


    private Converter<Jwt, AbstractAuthenticationToken> jwtAuthenticationConverter() {
        return jwt -> {
            String role = jwt.getClaimAsString(ActiveUserTokenValidator.ROLE_CLAIM);
            return new JwtAuthenticationToken(jwt,
                    Collections.singletonList(new SimpleGrantedAuthority("ROLE_" + role)), jwt.getSubject());
        };
    }
}
