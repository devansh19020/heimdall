package in.devansh.heimdall.management.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Lets the admin UI (heimdall-ui), served from its own origin, call this service with a bearer
 * token. Only the origins in GATEKEEPER_UI_ORIGINS are allowed. Cookies aren't used, so
 * credentials stay off, and a wildcard is refused so the list is always deliberate.
 */
@Configuration
public class CorsConfig {

    public static final String API_CONTENT_SECURITY_POLICY = "default-src 'none'; frame-ancestors 'none'";

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${security.cors.allowed-origins}") String allowedOrigins) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(parseOrigins(allowedOrigins));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "PATCH", "DELETE"));
        configuration.setAllowedHeaders(Arrays.asList("Authorization", "Content-Type", "X-Correlation-ID"));
        configuration.setExposedHeaders(Arrays.asList("X-Correlation-ID"));
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }

    static List<String> parseOrigins(String value) {
        List<String> origins = new ArrayList<String>();
        for(String part : value.split(",")) {
            String origin = part.trim();
            if(origin.isEmpty()) {
                continue;
            }
            if(origin.contains("*")) {
                throw new IllegalStateException("security.cors.allowed-origins must list origins, not a wildcard");
            }
            URI uri = URI.create(origin);
            if(uri.getScheme() == null || uri.getHost() == null
                    || (uri.getPath() != null && !uri.getPath().isEmpty())) {
                throw new IllegalStateException("Invalid UI origin '" + origin + "': use scheme://host[:port]");
            }
            origins.add(origin);
        }
        return origins;
    }
}
