package io.github.andruid929.leutils.api.oauth;

import org.jetbrains.annotations.NotNull;

import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * One authorization request for the authorization code flow with PKCE: the URL to open in the browser, and the
 * {@code state} and {@link PKCE} pair made for it, which the rest of the login needs.
 * <pre>{@code
 * try (OAuthServer server = OAuthServer.loopback()) {
 *     AuthorizationRequest request = AuthorizationRequest.builder(authorizationEndpoint, clientId)
 *             .redirectUri(server.getRedirectUri())
 *             .scopes("openid", "email")
 *             .build();
 *
 *     server.start(request.getState());
 *
 *     // open request.toUri() in the browser
 *
 *     OAuthCallback callback = server.awaitCallback(Duration.ofMinutes(5));
 *
 *     // exchange callback.getCode() and request.getPkce().getVerifier() for tokens
 * }
 * }</pre>
 * Each request has its own random {@code state} and PKCE pair, so build a new one for every login.
 *
 * @author Andrew Jones
 * @since 5.2.0
 */
public final class AuthorizationRequest {

    /**
     * The parameters this class sets itself, which {@link Builder#parameter} refuses, so a mistake can't replace the
     * state or the PKCE challenge.
     */
    private static final Set<String> RESERVED_PARAMETERS = Set.of("response_type", "client_id", "redirect_uri",
            "scope", "state", "code_challenge", "code_challenge_method");

    private final URI uri;

    private final URI redirectUri;

    private final String state;

    private final PKCE pkce;

    private AuthorizationRequest(@NotNull Builder builder) {
        this.redirectUri = builder.redirectUri;
        this.state = RandomTokens.newToken();
        this.pkce = PKCE.generate();

        Map<String, String> parameters = new LinkedHashMap<>();

        parameters.put("response_type", "code");
        parameters.put("client_id", builder.clientId);
        parameters.put("redirect_uri", redirectUri.toString());

        if (!builder.scopes.isEmpty()) {
            parameters.put("scope", String.join(" ", builder.scopes));
        }

        parameters.put("state", state);
        parameters.put("code_challenge", pkce.getChallenge());
        parameters.put("code_challenge_method", PKCE.CHALLENGE_METHOD);
        parameters.putAll(builder.extraParameters);

        this.uri = buildUri(builder.authorizationEndpoint, parameters);
    }

    private static @NotNull URI buildUri(@NotNull URI endpoint, @NotNull Map<String, String> parameters) {
        StringBuilder query = new StringBuilder();

        for (Map.Entry<String, String> parameter : parameters.entrySet()) {
            if (query.length() > 0) {
                query.append('&');
            }

            String key = URLEncoder.encode(parameter.getKey(), StandardCharsets.UTF_8);
            String value = URLEncoder.encode(parameter.getValue(), StandardCharsets.UTF_8);

            query.append(key).append('=').append(value);
        }

        String base = endpoint.toString();

        //An endpoint can carry its own query, such as a tenant, which has to be kept
        String separator = (endpoint.getRawQuery() == null) ? "?" : "&";

        return URI.create(base + separator + query);
    }

    /**
     * Starts a request to the given authorization endpoint.
     *
     * @param authorizationEndpoint the provider's authorization endpoint, such as
     *                              {@code https://accounts.google.com/o/oauth2/v2/auth}. It must use HTTPS, except on
     *                              this machine ({@code localhost} or a loopback address), for testing.
     * @param clientId              the client ID the provider gave the program.
     * @return a builder for the rest of the request.
     * @throws IllegalArgumentException if either is missing, or the endpoint isn't HTTPS or has a fragment.
     */
    public static @NotNull Builder builder(@NotNull URI authorizationEndpoint, @NotNull String clientId) {
        return new Builder(authorizationEndpoint, clientId);
    }

    /**
     * Get the URL to open in the browser.
     *
     * @return the authorization endpoint with every parameter added and encoded.
     */
    public @NotNull URI toUri() {
        return uri;
    }

    /**
     * Get the redirect URI the request was built with. The token request must send it again unchanged.
     *
     * @return the redirect URI.
     */
    public @NotNull URI getRedirectUri() {
        return redirectUri;
    }

    /**
     * Get the random {@code state} sent with the request. Give it to {@link OAuthServer#start(String)}, so a
     * redirect that doesn't carry it back is refused.
     *
     * @return the {@code state} value.
     */
    public @NotNull String getState() {
        return state;
    }

    /**
     * Get the PKCE pair whose challenge the request carries. Its verifier goes with the token request.
     *
     * @return the PKCE pair.
     */
    public @NotNull PKCE getPkce() {
        return pkce;
    }

    /**
     * Builds an {@link AuthorizationRequest}. Only the redirect URI is required.
     */
    @SuppressWarnings("ConstantValue")
    public static final class Builder {

        private final URI authorizationEndpoint;

        private final String clientId;

        private final List<String> scopes = new ArrayList<>();

        private final Map<String, String> extraParameters = new LinkedHashMap<>();

        private URI redirectUri;

        private Builder(URI authorizationEndpoint, String clientId) {
            if (authorizationEndpoint == null) {
                throw new IllegalArgumentException("The authorization endpoint is required");
            }

            if (clientId == null || clientId.isBlank()) {
                throw new IllegalArgumentException("The client ID is required");
            }

            requireSecureEndpoint(authorizationEndpoint);

            if (authorizationEndpoint.getRawFragment() != null) {
                throw new IllegalArgumentException("The authorization endpoint can't have a fragment (#...)");
            }

            this.authorizationEndpoint = authorizationEndpoint;
            this.clientId = clientId;
        }

        private static void requireSecureEndpoint(@NotNull URI endpoint) {
            String scheme = endpoint.getScheme();

            if ("https".equalsIgnoreCase(scheme)) {
                return;
            }

            if ("http".equalsIgnoreCase(scheme) && isOnThisMachine(endpoint.getHost())) {
                return;
            }

            throw new IllegalArgumentException("The authorization endpoint must use HTTPS: " + endpoint);
        }

        private static boolean isOnThisMachine(String host) {
            if (host == null) {
                return false;
            }

            if (host.equalsIgnoreCase("localhost")) {
                return true;
            }

            //Only literal addresses are checked, so no name is ever looked up
            if (!host.matches("[0-9.]+|\\[[0-9a-fA-F:.]+]")) {
                return false;
            }

            try {
                return InetAddress.getByName(host).isLoopbackAddress();

            } catch (UnknownHostException ignored) {
                return false;
            }
        }

        /**
         * Sets where the provider sends the browser back to, usually {@link OAuthServer#getRedirectUri()}. It must
         * match one registered with the provider exactly.
         *
         * @param redirectUri the redirect URI.
         * @return this builder.
         */
        public @NotNull Builder redirectUri(@NotNull URI redirectUri) {
            if (redirectUri == null) {
                throw new IllegalArgumentException("The redirect URI is required");
            }

            this.redirectUri = redirectUri;

            return this;
        }

        /**
         * Adds scopes to ask for. They're sent space-separated in one {@code scope} parameter, in the order added.
         *
         * @param scopes the scopes, such as {@code openid}.
         * @return this builder.
         */
        public @NotNull Builder scopes(@NotNull String... scopes) {
            if (scopes == null) {
                throw new IllegalArgumentException("Scopes can't be null");
            }

            for (String scope : scopes) {
                if (scope == null || scope.isBlank() || scope.contains(" ")) {
                    throw new IllegalArgumentException("A scope can't be blank or contain a space");
                }
            }

            Collections.addAll(this.scopes, scopes);

            return this;
        }

        /**
         * Adds a parameter the provider supports beyond the standard ones, such as Google's
         * {@code access_type=offline} for a refresh token. Adding the same name again replaces its value.
         *
         * @param name  the parameter's name.
         * @param value its value, which is encoded when the URL is built.
         * @return this builder.
         * @throws IllegalArgumentException if the name is one the request sets itself, such as {@code state}.
         */
        public @NotNull Builder parameter(@NotNull String name, @NotNull String value) {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("A parameter needs a name");
            }

            if (value == null) {
                throw new IllegalArgumentException("Parameter " + name + " needs a value");
            }

            if (RESERVED_PARAMETERS.contains(name)) {
                throw new IllegalArgumentException("Parameter " + name + " is set by the request itself");
            }

            extraParameters.put(name, value);

            return this;
        }

        /**
         * Builds the request, with a new random {@code state} and PKCE pair.
         *
         * @return the request.
         * @throws IllegalStateException if no redirect URI was set.
         */
        public @NotNull AuthorizationRequest build() {
            if (redirectUri == null) {
                throw new IllegalStateException("Set the redirect URI before building the request");
            }

            return new AuthorizationRequest(this);
        }
    }
}
