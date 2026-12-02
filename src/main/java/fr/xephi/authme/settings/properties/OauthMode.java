package fr.xephi.authme.settings.properties;

/**
 * How OAuth login applies to accounts.
 */
public enum OauthMode {

    /** OAuth is turned off. */
    DISABLED,

    /** Players may bind an OAuth account. Unbound accounts keep using a password. */
    OPTIONAL,

    /** Registration and login both require OAuth. */
    FORCED;

    public boolean isEnabled() {
        return this != DISABLED;
    }

    public boolean isForced() {
        return this == FORCED;
    }
}
