package com.endev.tutoring.security;

import com.endev.tutoring.model.Account;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import javax.crypto.SecretKey;

// Writes the pass: who issued it, who it is for, until when, the role and the profile id. Then HS256
// signs it. Only this service signs; catalog-service and booking-service only check.
// Anyone can read the payload, so it holds no email, no phone and no password.
@Service
public class TokenService {

    public static final Duration LIFETIME = Duration.ofMinutes(15);
    // the refresh token keeps a person signed in across page loads; it lives in an httpOnly cookie
    public static final Duration REFRESH_LIFETIME = Duration.ofDays(14);
    public static final String TYPE = JwtConfig.TYPE;
    public static final String REFRESH = JwtConfig.REFRESH;

    private final JwtEncoder encoder;
    private final JwtDecoder refreshDecoder;
    private final String issuer;

    public TokenService(JwtEncoder encoder, SecretKey jwtKey, JwtProperties jwt) {
        this.encoder = encoder;
        this.refreshDecoder = JwtConfig.refreshDecoder(jwtKey, jwt.issuer());
        this.issuer = jwt.issuer();
    }

    // Who, and until when; no roles. On refresh the roles are read again from the account,
    // so a 14-day token never carries a role the account no longer has.
    public String issueRefresh(String username) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(username)
                .issuedAt(now)
                .expiresAt(now.plus(REFRESH_LIFETIME))
                .claim(TYPE, REFRESH)
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    // the username inside a valid refresh token, or empty if it is forged, expired or not a refresh token
    public Optional<String> refreshSubject(String token) {
        try {
            return Optional.of(refreshDecoder.decode(token).getSubject());
        } catch (JwtException invalid) {
            return Optional.empty();
        }
    }

    // The access token: who, the role, and the profile id ("pid") that catalog and booking use to find
    // the caller's own profile and lessons without calling this service.
    public String issue(Account account) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(account.username())
                .issuedAt(now)
                .expiresAt(now.plus(LIFETIME))
                .claim("roles", List.of(account.role()))
                .claim(Caller.PROFILE_ID, account.profileId().toString())
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
