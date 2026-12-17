package io.github.andruid929.leutils.api.oauth;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static io.github.andruid929.leutils.stringutil.StringFormatter.interpolate;

/**
 * A short-lived server on this machine that receives the provider's redirect at the end of a login and hands the
 * authorization code to the program (RFC 8252's loopback redirect).
 * <p>
 * It listens on {@code 127.0.0.1} only, so nothing else on the network can reach it, and receives one login:
 * <ol>
 *     <li>Building it opens the port, so {@link #getRedirectUri()} is known before anything else happens.</li>
 *     <li>{@link #start(String)} starts listening, with the {@code state} the login was started with. A redirect
 *     that doesn't carry that {@code state} back is refused and doesn't end the wait.</li>
 *     <li>{@link #awaitCallback(Duration)} waits for the redirect and returns the code, or throws if the provider
 *     sent an error instead.</li>
 *     <li>{@link #close()} stops it and frees the port. The server's thread keeps the program running until then, so
 *     always use it in try-with-resources.</li>
 * </ol>
 * See {@link AuthorizationRequest} for a complete login. A server can't be started again once closed; build a new
 * one for the next login.
 *
 * @author Andrew Jones
 * @since 5.2.0
 */
@SuppressWarnings("ConstantValue")
public final class OAuthServer implements AutoCloseable {

    /**
     * The port that lets the system choose a free one, the default.
     */
    public static final int ANY_PORT = 0;

    /**
     * The path the redirect is received on unless another is set.
     */
    public static final String DEFAULT_PATH = "/callback";

    /**
     * The page shown in the browser after a successful redirect unless another is set.
     */
    public static final String DEFAULT_SUCCESS_MESSAGE = "You can now close this tab";

    private static final String WRONG_LOGIN_MESSAGE = "This page doesn't match the login the program is waiting for. "
            + "Start the login again from the program.";

    private static final String ALREADY_FINISHED_MESSAGE = "This login has already finished. You can close this tab.";

    private final HttpServer httpServer;

    private final String path;

    private final URI redirectUri;

    private final String successMessage;

    private final CompletableFuture<OAuthCallback> result = new CompletableFuture<>();

    /**
     * Guarded by {@code this}.
     */
    private Status status = Status.NEW;

    /**
     * Set once by {@link #start(String)}, before the server's thread starts.
     */
    private volatile String expectedState;

    private OAuthServer(@NotNull Builder builder) throws IOException {
        //Never InetAddress.getLoopbackAddress(), which is ::1 when IPv6 is preferred, while the URI may say 127.0.0.1
        InetAddress loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});

        this.httpServer = HttpServer.create(new InetSocketAddress(loopback, builder.port), 0);
        this.path = builder.path;
        this.successMessage = builder.successMessage;

        String uriString = interpolate("http://{}:{}{}",
                builder.redirectHost.getHost(), httpServer.getAddress().getPort(), path);

        this.redirectUri = URI.create(uriString);

        //Every path comes here, so a stray request such as /favicon.ico gets a proper 404
        httpServer.createContext("/", this::handle);
    }

    /**
     * Opens a server with the defaults: any free port, {@link #DEFAULT_PATH} and {@link RedirectHost#LOOPBACK_IP}.
     *
     * @return the server, not yet started.
     * @throws IOException if the port can't be opened.
     */
    public static @NotNull OAuthServer loopback() throws IOException {
        return builder().build();
    }

    /**
     * Start building a server with other settings, such as a fixed port.
     *
     * @return a new builder.
     */
    public static @NotNull Builder builder() {
        return new Builder();
    }

    /**
     * Get the URI the provider must send the browser back to. It is known as soon as the server is built.
     *
     * @return the redirect URI, such as {@code http://127.0.0.1:53682/callback}.
     */
    public @NotNull URI getRedirectUri() {
        return redirectUri;
    }

    /**
     * Get the port the server listens on.
     *
     * @return the port, the one the system chose when built with {@link #ANY_PORT}.
     */
    public int getPort() {
        return redirectUri.getPort();
    }

    /**
     * Starts listening for the redirect. Call it before opening the browser, so even a provider that redirects at once
     * finds the server ready.
     *
     * @param expectedState the {@code state} the login was started with, from {@link AuthorizationRequest#getState()}.
     * @throws IllegalArgumentException if the state is missing.
     * @throws IllegalStateException    if the server was already started or is closed.
     */
    public synchronized void start(@NotNull String expectedState) {
        if (expectedState == null || expectedState.isBlank()) {
            throw new IllegalArgumentException("The expected state is required");
        }

        if (status == Status.STARTED) {
            throw new IllegalStateException("The server is already started");
        }

        if (status == Status.CLOSED) {
            throw new IllegalStateException("The server is closed. Build a new one for another login");
        }

        this.expectedState = expectedState;

        httpServer.start();

        status = Status.STARTED;
    }

    /**
     * Waits for the provider's redirect. If the wait times out it can be called again, and once the redirect has
     * arrived every call gives the same answer.
     * <p>
     * Until a redirect arrives, the authorization URL can be opened again as often as needed, since its
     * {@code state} and PKCE challenge stay the same. Say so when showing the URL: a provider can lose the way back
     * after its own login page, such as Spotify sending a browser that wasn't signed in to its web player, and
     * opening the URL again once signed in finishes the login without starting over.
     *
     * @param timeout how long to wait, such as five minutes for a person to log in.
     * @return the code the redirect carried.
     * @throws OAuthException        if the provider sent an error instead of a code, such as {@code access_denied}
     *                               when the user refused.
     * @throws TimeoutException      if no redirect arrived in time.
     * @throws InterruptedException  if the waiting thread was interrupted.
     * @throws IllegalStateException if the server wasn't started, or was closed before a redirect arrived.
     */
    public @NotNull OAuthCallback awaitCallback(@NotNull Duration timeout)
            throws OAuthException, TimeoutException, InterruptedException {

        if (timeout == null || timeout.isNegative()) {
            throw new IllegalArgumentException("The timeout must be zero or more");
        }

        synchronized (this) {
            if (status == Status.NEW) {
                throw new IllegalStateException("Call start() before waiting for the redirect");
            }
        }

        try {
            return result.get(timeout.toNanos(), TimeUnit.NANOSECONDS);

        } catch (ExecutionException e) {
            Throwable cause = e.getCause();

            if (cause instanceof OAuthException) {
                throw (OAuthException) cause;
            }

            if (cause instanceof IllegalStateException) {
                throw (IllegalStateException) cause;
            }

            throw new IllegalStateException("Receiving the redirect failed", cause);

        } catch (TimeoutException ignored) {
            throw new TimeoutException("No redirect arrived within " + timeout.toSeconds() + " seconds");
        }
    }

    /**
     * Stops the server and frees its port. A thread waiting in {@link #awaitCallback(Duration)} gets an
     * {@link IllegalStateException}. Calling it again does nothing.
     */
    @Override
    public synchronized void close() {
        if (status == Status.CLOSED) {
            return;
        }

        //The port is only released by the server's own thread, so one that never started keeps it until it starts
        if (status == Status.NEW) {
            httpServer.start();
        }

        status = Status.CLOSED;

        //Every response is written before the result is set, so nothing is cut off by stopping at once
        httpServer.stop(0);

        result.completeExceptionally(new IllegalStateException("The server was closed before a redirect arrived"));
    }

    private void handle(@NotNull HttpExchange exchange) throws IOException {
        try {
            respondTo(exchange);

        } finally {
            exchange.close();
        }
    }

    private void respondTo(@NotNull HttpExchange exchange) throws IOException {
        if (!path.equals(exchange.getRequestURI().getPath())) {
            respond(exchange, 404, "Not found");

            return;
        }

        if (!"GET".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET");

            respond(exchange, 405, "Only GET is supported");
            return;
        }

        Map<String, String> parameters;

        try {
            parameters = parseQuery(exchange.getRequestURI().getRawQuery());

        } catch (IllegalArgumentException e) {
            respond(exchange, 400, WRONG_LOGIN_MESSAGE);

            return;
        }

        String state = parameters.get("state");

        if (!isExpectedState(state)) {
            //Doesn't end the wait: it may be a stale tab, or another program trying to end the login
            respond(exchange, 400, WRONG_LOGIN_MESSAGE);

            return;
        }

        if (result.isDone()) {
            respond(exchange, 400, ALREADY_FINISHED_MESSAGE);

            return;
        }

        String error = parameters.get("error");

        if (error != null) {
            String description = parameters.get("error_description");

            respond(exchange, 200, "The login didn't go through (" + error + "). "
                    + "You can close this tab and go back to the program.");

            String errorDescription = describeError(error, description);

            result.completeExceptionally(new OAuthException(errorDescription, error, description));

            return;
        }

        String code = parameters.get("code");

        if (code == null || code.isEmpty()) {
            respond(exchange, 400, "The login didn't send a code back. Start the login again from the program.");

            result.completeExceptionally(new OAuthException("The redirect carried neither a code nor an error",
                    null, null));
            return;
        }

        respond(exchange, 200, successMessage);

        result.complete(new OAuthCallback(code, state));
    }

    private boolean isExpectedState(String state) {
        if (state == null) {
            return false;
        }

        //A comparison that takes the same time however many matches, so the state can't be guessed bit by bit
        return MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8),
                expectedState.getBytes(StandardCharsets.UTF_8));
    }

    private static @NotNull String describeError(@NotNull String error, String description) {
        String message = "The provider sent an error instead of a code: " + error;

        return (description == null) ? message : message + " (" + description + ")";
    }

    /**
     * Decodes a redirect's query. A parameter sent more than once is refused, since OAuth forbids it, and it's the
     * usual way to smuggle in a second value.
     *
     * @throws IllegalArgumentException if a parameter repeats or the encoding is broken.
     */
    private static @NotNull Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> parameters = new HashMap<>();

        if (rawQuery == null || rawQuery.isEmpty()) {
            return parameters;
        }

        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }

            int equals = pair.indexOf('=');

            String name = URLDecoder.decode((equals < 0) ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
            String value = (equals < 0) ? "" : URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);

            if (parameters.put(name, value) != null) {
                throw new IllegalArgumentException("Parameter " + name + " is repeated");
            }
        }

        return parameters;
    }

    private static void respond(@NotNull HttpExchange exchange, int status, @NotNull String message)
            throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);

        //Plain text the browser can't treat as HTML, since the error page repeats what the redirect carried
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");

        exchange.sendResponseHeaders(status, body.length);

        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /**
     * Builds an {@link OAuthServer}. Every setting has a default.
     */
    public static final class Builder {

        private int port = ANY_PORT;

        private String path = DEFAULT_PATH;

        private RedirectHost redirectHost = RedirectHost.LOOPBACK_IP;

        private String successMessage = DEFAULT_SUCCESS_MESSAGE;

        private Builder() {
        }

        /**
         * Sets a fixed port, for a provider that only accepts the exact redirect URI registered with it. The default,
         * {@link #ANY_PORT}, lets the system choose a free one, which avoids clashing with other programs.
         *
         * @param port the port, from 0 to 65535.
         * @return this builder.
         */
        public @NotNull Builder port(int port) {
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("A port must be from 0 to 65535: " + port);
            }

            this.port = port;

            return this;
        }

        /**
         * Sets the path the redirect is received on, {@link #DEFAULT_PATH} by default. Only this exact path is
         * answered; any other gets a 404.
         *
         * @param path the path, starting with {@code /}, using only letters, digits and {@code - . _ ~ /}.
         * @return this builder.
         */
        public @NotNull Builder path(@NotNull String path) {
            if (path == null || !path.matches("/[A-Za-z0-9._~/-]*")) {
                throw new IllegalArgumentException("A path must start with / and use only letters, digits and "
                        + "- . _ ~ /");
            }

            this.path = path;

            return this;
        }

        /**
         * Sets the host name the redirect URI uses, {@link RedirectHost#LOOPBACK_IP} by default.
         *
         * @param redirectHost the host name to use.
         * @return this builder.
         */
        public @NotNull Builder redirectHost(@NotNull RedirectHost redirectHost) {
            if (redirectHost == null) {
                throw new IllegalArgumentException("The redirect host is required");
            }

            this.redirectHost = redirectHost;

            return this;
        }

        /**
         * Sets the text shown in the browser after a successful redirect, {@link #DEFAULT_SUCCESS_MESSAGE} by default.
         *
         * @param successMessage the text, shown as plain text.
         * @return this builder.
         */
        public @NotNull Builder successMessage(@NotNull String successMessage) {
            if (successMessage == null || successMessage.isBlank()) {
                throw new IllegalArgumentException("The success message can't be blank");
            }

            this.successMessage = successMessage;

            return this;
        }

        /**
         * Opens the server's port. It doesn't listen until {@link OAuthServer#start(String)}.
         *
         * @return the server.
         * @throws IOException if the port can't be opened, such as a fixed port another program is using.
         */
        public @NotNull OAuthServer build() throws IOException {
            return new OAuthServer(this);
        }
    }

    private enum Status {NEW, STARTED, CLOSED}
}
