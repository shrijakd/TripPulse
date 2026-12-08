package com.trippulse.dashboard.adapter.out.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.security.converter.RsaKeyConverters;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.RSAPublicKeySpec;
import java.util.Map;

/**
 * The RSA key that signs access tokens. Only its public half leaves the process, through the JWK
 * set every other service reads. The key id is the RFC 7638 thumbprint, so a new key gets a new id
 * and services fetch it when they first see a token signed with it.
 */
public final class SigningKey {

    private static final Logger log = LoggerFactory.getLogger(SigningKey.class);

    private final RSAKey jwk;

    private SigningKey(RSAPublicKey publicKey, RSAPrivateKey privateKey) {
        try {
            RSAKey base = new RSAKey.Builder(publicKey).privateKey(privateKey).keyUse(KeyUse.SIGNATURE).build();
            this.jwk = new RSAKey.Builder(base).keyID(base.computeThumbprint().toString()).build();
        } catch (JOSEException e) {
            throw new IllegalStateException("cannot build the signing key", e);
        }
    }

    /** A fresh 2048-bit key: fine for one instance; every token ends when the process does. */
    public static SigningKey generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            SigningKey key = new SigningKey((RSAPublicKey) pair.getPublic(), (RSAPrivateKey) pair.getPrivate());
            log.warn("Signing access tokens with a key generated at startup (kid {}). Tokens stop working when this "
                    + "process restarts; set DASHBOARD_SIGNING_KEY_LOCATION for a stable or shared key.", key.keyId());
            return key;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads a PEM PKCS#8 RSA private key ("-----BEGIN PRIVATE KEY-----"); the public key is derived from it. */
    public static SigningKey fromPem(Resource location) {
        try (InputStream in = location.getInputStream()) {
            RSAPrivateKey privateKey = RsaKeyConverters.pkcs8().convert(in);
            if (!(privateKey instanceof RSAPrivateCrtKey crt)) {
                throw new IllegalArgumentException("the signing key must be a full RSA private key (CRT form)");
            }
            BigInteger modulus = crt.getModulus();
            if (modulus.bitLength() < 2048) {
                throw new IllegalArgumentException("the signing key must be at least 2048 bits");
            }
            RSAPublicKey publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(modulus, crt.getPublicExponent()));
            SigningKey key = new SigningKey(publicKey, privateKey);
            log.info("Signing access tokens with the key from {} (kid {})", location.getDescription(), key.keyId());
            return key;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the signing key from " + location.getDescription(), e);
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            throw new IllegalStateException("invalid signing key in " + location.getDescription(), e);
        }
    }

    public RSAKey jwk() {
        return jwk;
    }

    public String keyId() {
        return jwk.getKeyID();
    }

    public RSAPublicKey publicKey() {
        try {
            return jwk.toRSAPublicKey();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The public JWK set, as served at /.well-known/jwks.json. Never contains the private part. */
    public Map<String, Object> publicJwkSet() {
        return new JWKSet(jwk.toPublicJWK()).toJSONObject(true);
    }
}
