package com.trippulse.dashboard.adapter.in.web;

import com.trippulse.dashboard.adapter.out.security.SigningKey;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/**
 * The public key every other service uses to check tokens (RFC 7517). Open: a public key is public.
 * Services cache it and fetch it again when a token arrives with an unknown key id.
 */
@RestController
public class JwksController {

    public static final String PATH = "/.well-known/jwks.json";

    private final SigningKey key;

    public JwksController(SigningKey key) {
        this.key = key;
    }

    @GetMapping(value = PATH, produces = "application/jwk-set+json")
    public ResponseEntity<Map<String, Object>> jwks() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5))).body(key.publicJwkSet());
    }
}
