package ar.edu.utn.frc.tup.p4.usersservice.shared.mail;

/**
 * Hides a mailbox while keeping it recognizable: the first character of the
 * local part, asterisks for the rest, then the domain. {@code maria@gmail.com}
 * becomes {@code m****@gmail.com}.
 */
public final class EmailMask {

    private EmailMask() {
    }

    /**
     * Masks an email address.
     *
     * @param email the address to mask
     * @return the masked address, or the original value when it has no domain
     */
    public static String of(String email) {
        if (email == null || email.isBlank()) {
            return "";
        }
        int at = email.indexOf('@');
        if (at <= 0 || at == email.length() - 1) {
            return email;
        }
        String local = email.substring(0, at);
        String domain = email.substring(at);
        return local.charAt(0) + "*".repeat(local.length() - 1) + domain;
    }
}
