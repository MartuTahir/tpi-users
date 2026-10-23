package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the opaque reference that stands for an account in a public URL.
 *
 * @param key base64 of 16 random bytes. Blank derives it from the TOTP master key, so nothing new
 *            has to be configured; set it when the references must outlive a rotation of that key.
 */
// Javadoc kept whole: the reasoning does not fit six short lines.
@SuppressWarnings("PMD.CommentSize")
@ConfigurationProperties(prefix = "users.public-ref")
public record PublicRefProperties(String key) {

    @Override
    public String toString() {
        return "PublicRefProperties[key=" + (key == null || key.isBlank() ? "derived" : "set") + "]";
    }
}
