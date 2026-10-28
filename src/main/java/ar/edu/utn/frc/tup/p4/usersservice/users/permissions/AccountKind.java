package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

/**
 * Who holds permissions: an account of an organization or a platform
 * account. It decides which catalogue scope the account may hold.
 */
public enum AccountKind {

    /** An account that belongs to one organization. */
    ORGANIZATION("organization"),

    /** A platform account, with no organization. */
    PLATFORM("platform");

    /** The catalogue {@code scope} value this kind may hold. */
    private final String catalogueScope;

    AccountKind(String value) {
        this.catalogueScope = value;
    }

    /**
     * Returns the catalogue scope this kind of account may hold.
     *
     * @return {@code organization} or {@code platform}
     */
    public String scope() {
        return catalogueScope;
    }
}
