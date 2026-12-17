package io.github.andruid929.leutils.api.oauth;

import org.jetbrains.annotations.NotNull;

/**
 * A successful redirect back from the provider: the authorization code, whose {@code state} already matched the one
 * the login started with.
 *
 * @author Andrew Jones
 * @since 5.2.0
 */
public final class OAuthCallback {

    private final String code;

    private final String state;

    OAuthCallback(@NotNull String code, @NotNull String state) {
        this.code = code;
        this.state = state;
    }

    /**
     * Get the authorization code to exchange for tokens. It works once and only for a short time, and whoever holds
     * it with the PKCE verifier can get the tokens, so never log it.
     *
     * @return the authorization code, decoded.
     */
    public @NotNull String getCode() {
        return code;
    }

    /**
     * Get the {@code state} the redirect carried, which matched the expected one.
     *
     * @return the {@code state} value.
     */
    public @NotNull String getState() {
        return state;
    }

    /**
     * Leaves out the code, so logging the callback never reveals it.
     *
     * @return a description without the code.
     */
    @Override
    public String toString() {
        return "OAuthCallback[code=<hidden>]";
    }
}
