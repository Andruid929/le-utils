package io.github.andruid929.leutils.api.oauth;

import org.jetbrains.annotations.NotNull;

/**
 * The host name an {@link OAuthServer}'s redirect URI uses. The server always listens on {@code 127.0.0.1} either way,
 * so it can only be reached from this machine; this only decides what the URI says, which must match what's
 * registered with the provider exactly.
 *
 * @author Andrew Jones
 * @since 5.2.0
 */
public enum RedirectHost {

    /**
     * {@code http://127.0.0.1:<port>/...}, which RFC 8252 recommends, since the browser can't resolve it anywhere
     * else. Google and most providers accept any port with it.
     */
    LOOPBACK_IP("127.0.0.1"),

    /**
     * {@code http://localhost:<port>/...}, for a provider that only accepts {@code localhost}. A browser may try
     * {@code ::1} first, then falls back to {@code 127.0.0.1}.
     */
    LOCALHOST("localhost");

    private final String host;

    RedirectHost(@NotNull String host) {
        this.host = host;
    }

    /**
     * Get the host as it is written in the redirect URI.
     *
     * @return the host, such as {@code 127.0.0.1}.
     */
    public @NotNull String getHost() {
        return host;
    }
}
