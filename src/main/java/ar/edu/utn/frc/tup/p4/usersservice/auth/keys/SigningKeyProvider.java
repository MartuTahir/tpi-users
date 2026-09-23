package ar.edu.utn.frc.tup.p4.usersservice.auth.keys;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;

/** Provides mounted signing keys without defining how they are stored. */
public interface SigningKeyProvider {

    /**
     * Returns the private signing key, used to sign tokens issued by this service.
     *
     * @return the {@link RSAKey} holding the private key material.
     */
    RSAKey signingKey();

    /**
     * Returns the public JWKS, exposed at {@code /.well-known/jwks.json} so the
     * gateway and other consumers can verify tokens.
     *
     * @return the {@link JWKSet} containing only public keys.
     */
    JWKSet publicJwks();
}
