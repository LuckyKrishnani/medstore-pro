package com.medstore.server;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.JWTVerifier;
import com.medstore.model.User;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Issues and verifies the signed login tokens (JWT, HMAC-SHA256). */
public final class TokenService {

    private static final String ISSUER = "medstore-cloud";

    private final Algorithm   algorithm;
    private final JWTVerifier verifier;
    private final int         hours;

    public TokenService(String secret, int hours) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException(
                "JWT_SECRET must be set to a random string of at least 32 characters");
        }
        this.algorithm = Algorithm.HMAC256(secret);
        this.verifier  = JWT.require(algorithm).withIssuer(ISSUER).build();
        this.hours     = hours;
    }

    public static final class Issued {
        public final String token;
        public final long   expiresAtEpochSec;
        Issued(String token, long exp) { this.token = token; this.expiresAtEpochSec = exp; }
    }

    public Issued issue(User user) {
        Instant exp = Instant.now().plus(hours, ChronoUnit.HOURS);
        String token = JWT.create()
                .withIssuer(ISSUER)
                .withSubject(user.getUserId())
                .withIssuedAt(Instant.now())
                .withExpiresAt(exp)
                .sign(algorithm);
        return new Issued(token, exp.getEpochSecond());
    }

    /** @return the user id inside a valid, unexpired token; throws on anything else. */
    public String verify(String token) {
        DecodedJWT jwt = verifier.verify(token);
        return jwt.getSubject();
    }
}
