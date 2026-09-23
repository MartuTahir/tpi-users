package ar.edu.utn.frc.tup.p4.usersservice.auth.keys.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.keys.SigningKeyProvider;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.List;
import java.util.stream.Stream;

/** Loads mounted PEM files and deliberately has no in-memory key fallback. */
@Component
public class FileSystemSigningKeyProvider implements SigningKeyProvider {

    /** Active RSA key: it signs the tokens and publishes its public half. */
    private final RSAKey activeSigningKey;

    /** Every public key served through the JWKS endpoint. */
    private final JWKSet publicKeySet;

    /**
     * Loads the mounted key material, refusing to start without it.
     *
     * @param properties paths of the private key and of the public key directory
     */
    public FileSystemSigningKeyProvider(JwtProperties properties) {
        Path privateKeyPath = Path.of(properties.privateKeyPath());
        if (!Files.isReadable(privateKeyPath)) {
            throw new IllegalStateException(
                    "Cannot read private key at " + privateKeyPath
                            + ". DEC-18 requires keys to be mounted as secrets; no in-memory fallback exists.");
        }

        List<JWK> publicKeys = readPublicKeys(Path.of(properties.publicKeysDir()));
        RSAKey activePublicKey = publicKeys.stream()
                .map(RSAKey.class::cast)
                .filter(key -> key.getKeyID().equals(properties.activeKid()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Active kid '" + properties.activeKid() + "' has no public key in "
                                + properties.publicKeysDir()));

        try {
            RSAPrivateKey privateKey = (RSAPrivateKey) JWK
                    .parseFromPEMEncodedObjects(Files.readString(privateKeyPath))
                    .toRSAKey()
                    .toPrivateKey();
            this.activeSigningKey = new RSAKey.Builder(activePublicKey)
                    .privateKey(privateKey)
                    .keyID(properties.activeKid())
                    .build();
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot parse private key at " + privateKeyPath, exception);
        }

        this.publicKeySet = new JWKSet(publicKeys);
    }

    private List<JWK> readPublicKeys(Path directory) {
        try (Stream<Path> files = Files.list(directory)) {
            return files
                    .filter(path -> path.toString().endsWith(".pem"))
                    .sorted()
                    .map(this::readPublicKey)
                    .toList();
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read public key directory " + directory, exception);
        }
    }

    private JWK readPublicKey(Path path) {
        try {
            String filename = path.getFileName().toString();
            String kid = filename.substring(0, filename.length() - ".pem".length());
            RSAPublicKey publicKey = (RSAPublicKey) JWK
                    .parseFromPEMEncodedObjects(Files.readString(path))
                    .toRSAKey()
                    .toPublicKey();
            return new RSAKey.Builder(publicKey)
                    .keyID(kid)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .build();
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot parse public key at " + path, exception);
        }
    }

    /**
     * Returns the key that signs new tokens.
     *
     * @return the active RSA signing key
     */
    @Override
    public RSAKey signingKey() {
        return activeSigningKey;
    }

    /**
     * Returns the public keys published through the JWKS endpoint.
     *
     * @return the public half of every mounted key
     */
    @Override
    public JWKSet publicJwks() {
        return publicKeySet.toPublicJWKSet();
    }
}
