package io.github.andruid929.leutils.api.oauth;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The provider sent the browser back without an authorization code: the user refused or cancelled, or the provider
 * reported an error, such as an unknown client or redirect URI.
 *
 * @author Andrew Jones
 * @since 5.2.0
 */
public final class OAuthException extends Exception {

    private static final long serialVersionUID = 929L;

    /**
     * The provider's {@code error} code, or {@code null} if the redirect carried neither a code nor an error.
     */
    private final String error;

    /**
     * The provider's {@code error_description}, or {@code null} if it sent none.
     */
    private final String errorDescription;

    OAuthException(@NotNull String message, @Nullable String error, @Nullable String errorDescription) {
        super(message);

        this.error = error;
        this.errorDescription = errorDescription;
    }

    /**
     * Get the {@code error} code the provider sent back.
     *
     * @return the code, such as {@code access_denied} when the user refused, or {@code null} if the redirect carried
     * neither a code nor an error.
     */
    public @Nullable String getError() {
        return error;
    }

    /**
     * Get the {@code error_description} the provider sent back, a message meant for developers.
     *
     * @return the description, or {@code null} if the provider sent none.
     */
    public @Nullable String getErrorDescription() {
        return errorDescription;
    }
}
