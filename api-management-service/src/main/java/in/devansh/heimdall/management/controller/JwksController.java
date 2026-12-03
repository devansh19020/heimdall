package in.devansh.heimdall.management.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import in.devansh.heimdall.management.config.JwtKeys;

/**
 * The public keys that verify management's tokens (RFC 7517). Analytics reads them from here,
 * so it never holds signing material. Public by design.
 */
@RestController
public class JwksController {

    public static final String PATH = "/.well-known/jwks.json";

    private final JwtKeys jwtKeys;

    public JwksController(JwtKeys jwtKeys) {
        this.jwtKeys = jwtKeys;
    }

    @GetMapping(PATH)
    public ResponseEntity<Map<String, Object>> keys() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
                .body(jwtKeys.toPublicJson());
    }
}
