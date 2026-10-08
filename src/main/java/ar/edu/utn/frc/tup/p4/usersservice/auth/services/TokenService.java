package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.keys.SigningKeyProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.stereotype.Service;

import java.time.Duration;

/** Signs compact RS256 tokens with the active mounted key. */
@Service
public class TokenService {

    /** Provider of the active signing key. */
    private final SigningKeyProvider keys;

    /** Token lifetimes and issuer. */
    private final JwtProperties properties;

    /**
     * Creates the service with the key provider and the JWT configuration.
     *
     * @param keyProvider the provider of the active signing key
     * @param jwtProperties the JWT configuration
     */
    public TokenService(SigningKeyProvider keyProvider, JwtProperties jwtProperties) {
        this.keys = keyProvider;
        this.properties = jwtProperties;
    }

    /**
     * Signs an access token for a person.
     *
     * @param claims the claims to sign
     * @return the compact RS256 token
     */
    public String signPersonToken(TokenClaims claims) {
        return sign(claims, properties.accessTtl(), false);
    }

    /**
     * Signs a service token.
     *
     * @param claims the claims to sign
     * @return the compact RS256 token
     */
    public String signServiceToken(TokenClaims claims) {
        return sign(claims, properties.serviceTtl(), false);
    }

    /**
     * Signs an assessment token with its caller-provided expiration.
     *
     * @param claims the assessment claims to sign
     * @return the compact RS256 token
     */
    public String signAssessmentToken(TokenClaims claims) {
        return sign(claims, Duration.ZERO, true);
    }

    private String sign(TokenClaims claims, Duration lifetime, boolean assessment) {
        try {
            var signingKey = keys.signingKey();
            JWSHeader.Builder headerBuilder = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(signingKey.getKeyID());
            if (assessment) {
                headerBuilder.type(JOSEObjectType.JWT);
            }
            JWSHeader header = headerBuilder.build();
            SignedJWT jwt = new SignedJWT(
                    header,
                    claims.toClaimsSet(properties.issuer(), lifetime));
            jwt.sign(new RSASSASigner(signingKey.toPrivateKey()));
            return jwt.serialize();
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not sign JWT", exception);
        }
    }
}
