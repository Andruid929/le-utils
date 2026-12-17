package io.github.andruid929.leutils.api.oauth;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

//A test that waits for a redirect that never comes fails here instead of hanging the build
@Timeout(30)
class OAuthServerTest {

    private static final String STATE = "k3QxV9yq2-Lr8mZ_bT0wPcN5aE7uJ4sH1fGdY6iXoWv";

    private static final Duration SHORT_WAIT = Duration.ofMillis(300);

    private static final HttpClient BROWSER = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    /**
     * Visits the redirect URI with the given query, as the browser does when the provider sends it back.
     */
    private static HttpResponse<String> redirect(OAuthServer server, String query)
            throws IOException, InterruptedException {

        return get(URI.create(server.getRedirectUri() + "?" + query));
    }

    /**
     * Sends a request line as written, for a query Java's URI refuses to build, such as a broken % escape. Returns the
     * status code.
     */
    private static int rawStatus(OAuthServer server, String query) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", server.getPort())) {
            socket.setSoTimeout(5000);

            String request = "GET " + server.getRedirectUri().getPath() + "?" + query + " HTTP/1.1\r\n"
                    + "Host: 127.0.0.1\r\nConnection: close\r\n\r\n";

            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));

            String statusLine = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.US_ASCII)).readLine();

            //"HTTP/1.1 400 Bad Request"
            return Integer.parseInt(statusLine.split(" ")[1]);
        }
    }

    private static HttpResponse<String> get(URI uri) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).build();

        return BROWSER.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("The redirect URI is on 127.0.0.1 with a real port before the server starts")
    void redirectUriKnownBeforeStart() throws IOException {
        try (OAuthServer server = OAuthServer.loopback()) {
            URI uri = server.getRedirectUri();

            assertEquals("http", uri.getScheme());
            assertEquals("127.0.0.1", uri.getHost());
            assertTrue(uri.getPort() > 0);
            assertEquals(uri.getPort(), server.getPort());
            assertEquals("/callback", uri.getPath());
        }
    }

    @Test
    @DisplayName("The redirect URI can say localhost, for providers that only accept it")
    void redirectUriWithLocalhost() throws IOException {
        try (OAuthServer server = OAuthServer.builder().redirectHost(RedirectHost.LOCALHOST).path("/oauth/done")
                .build()) {

            assertEquals("localhost", server.getRedirectUri().getHost());
            assertEquals("/oauth/done", server.getRedirectUri().getPath());
        }
    }

    @Test
    @DisplayName("A Google-style redirect hands over the decoded code and shows the success page")
    void successfulRedirect() throws Exception {
        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            //Google's codes start with "4/", which arrives encoded, and its redirects also carry the scopes
            HttpResponse<String> page = redirect(server, "state=" + STATE
                    + "&code=4%2F0AeanS0ab-Xy_12&scope=email+openid&authuser=0&prompt=consent");

            assertEquals(200, page.statusCode());
            assertEquals(OAuthServer.DEFAULT_SUCCESS_MESSAGE, page.body());
            assertEquals("text/plain; charset=utf-8", page.headers().firstValue("Content-Type").orElse(null));

            OAuthCallback callback = server.awaitCallback(Duration.ofSeconds(5));

            assertEquals("4/0AeanS0ab-Xy_12", callback.getCode());
            assertEquals(STATE, callback.getState());
            assertFalse(callback.toString().contains(callback.getCode()));
        }
    }

    @Test
    @DisplayName("A refused login throws with the provider's error, and the browser is told")
    void refusedLogin() throws Exception {
        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            HttpResponse<String> page = redirect(server,
                    "error=access_denied&error_description=The+user+denied+access&state=" + STATE);

            assertEquals(200, page.statusCode());
            assertTrue(page.body().contains("access_denied"), page.body());

            OAuthException e = assertThrows(OAuthException.class, () -> server.awaitCallback(Duration.ofSeconds(5)));

            assertEquals("access_denied", e.getError());
            assertEquals("The user denied access", e.getErrorDescription());
        }
    }

    @Test
    @DisplayName("A redirect with the wrong or no state is refused and the wait goes on")
    void wrongStateDoesNotEndWait() throws Exception {
        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            //A stale tab from an earlier login, another program, and a redirect that lost its state
            assertEquals(400, redirect(server, "code=stolen&state=someone-elses-state").statusCode());
            assertEquals(400, redirect(server, "error=access_denied&state=someone-elses-state").statusCode());
            assertEquals(400, redirect(server, "code=no-state").statusCode());
            assertEquals(400, get(server.getRedirectUri()).statusCode());

            assertThrows(TimeoutException.class, () -> server.awaitCallback(SHORT_WAIT));

            redirect(server, "code=real&state=" + STATE);

            assertEquals("real", server.awaitCallback(Duration.ofSeconds(5)).getCode());
        }
    }

    @Test
    @DisplayName("A parameter sent twice is refused, so a second code can't be smuggled in")
    void repeatedParameterRefused() throws Exception {
        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            assertEquals(400, redirect(server, "code=first&code=second&state=" + STATE).statusCode());
            assertEquals(400, redirect(server, "code=x&state=" + STATE + "&state=" + STATE).statusCode());
            assertEquals(400, rawStatus(server, "code=%ZZ&state=" + STATE));

            assertThrows(TimeoutException.class, () -> server.awaitCallback(SHORT_WAIT));
        }
    }

    @Test
    @DisplayName("Other paths get a 404 and other methods a 405, without ending the wait")
    void otherRequestsIgnored() throws Exception {
        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            URI base = server.getRedirectUri();

            //Browsers ask for a favicon, and matching by prefix would let /callbackxyz through
            assertEquals(404, get(base.resolve("/favicon.ico")).statusCode());
            assertEquals(404, get(URI.create(base + "xyz?code=x&state=" + STATE)).statusCode());

            HttpRequest post = HttpRequest.newBuilder(URI.create(base + "?code=x&state=" + STATE))
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .timeout(Duration.ofSeconds(5))
                    .build();

            HttpResponse<String> response = BROWSER.send(post, HttpResponse.BodyHandlers.ofString());

            assertEquals(405, response.statusCode());
            assertEquals("GET", response.headers().firstValue("Allow").orElse(null));

            assertThrows(TimeoutException.class, () -> server.awaitCallback(SHORT_WAIT));
        }
    }

    @Test
    @DisplayName("A redirect after the first one is refused and the first code is kept")
    void secondRedirectRefused() throws Exception {
        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            redirect(server, "code=first&state=" + STATE);

            //The user reloads the tab
            assertEquals(400, redirect(server, "code=second&state=" + STATE).statusCode());

            assertEquals("first", server.awaitCallback(Duration.ofSeconds(5)).getCode());
            assertEquals("first", server.awaitCallback(Duration.ZERO).getCode());
        }
    }

    @Test
    @DisplayName("A redirect with the right state but neither code nor error ends the wait with an error")
    void neitherCodeNorError() throws Exception {
        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            assertEquals(400, redirect(server, "state=" + STATE).statusCode());

            OAuthException e = assertThrows(OAuthException.class, () -> server.awaitCallback(Duration.ofSeconds(5)));

            assertNull(e.getError());
        }
    }

    @Test
    @DisplayName("A timed-out wait can be retried, and the redirect is still received")
    void waitCanBeRetried() throws Exception {
        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            assertThrows(TimeoutException.class, () -> server.awaitCallback(SHORT_WAIT));

            redirect(server, "code=late&state=" + STATE);

            assertEquals("late", server.awaitCallback(Duration.ofSeconds(5)).getCode());
        }
    }

    @Test
    @DisplayName("Closing while another thread waits ends its wait")
    void closeEndsWait() throws Exception {
        OAuthServer server = OAuthServer.loopback();

        server.start(STATE);

        CompletableFuture<Void> closing = CompletableFuture.runAsync(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            server.close();
        });

        assertThrows(IllegalStateException.class, () -> server.awaitCallback(Duration.ofSeconds(10)));

        closing.join();
    }

    @Test
    @DisplayName("Start, wait and close are refused or ignored when used out of order")
    void lifecycleOutOfOrder() throws IOException {
        OAuthServer server = OAuthServer.loopback();

        assertThrows(IllegalStateException.class, () -> server.awaitCallback(SHORT_WAIT));
        assertThrows(IllegalArgumentException.class, () -> server.start(" "));

        server.start(STATE);

        assertThrows(IllegalStateException.class, () -> server.start(STATE));

        server.close();

        assertDoesNotThrow(server::close);
        assertThrows(IllegalStateException.class, () -> server.start(STATE));
        assertThrows(IllegalStateException.class, () -> server.awaitCallback(SHORT_WAIT));

        //Closing one that never started is fine too
        assertDoesNotThrow(() -> OAuthServer.loopback().close());
    }

    @Test
    @DisplayName("Closing frees a fixed port for the next login, and a port in use is refused")
    void closeFreesPort() throws IOException {
        int port;

        try (OAuthServer first = OAuthServer.loopback()) {
            port = first.getPort();

            first.start(STATE);

            //A second login on the same fixed port while the first is still waiting
            assertThrows(IOException.class, () -> OAuthServer.builder().port(port).build());
        }

        try (OAuthServer again = OAuthServer.builder().port(port).build()) {
            assertEquals(port, again.getPort());
        }

        //One that was built but never started frees its port too
        OAuthServer.builder().port(port).build().close();

        assertDoesNotThrow(() -> OAuthServer.builder().port(port).build().close());
    }

    @Test
    @DisplayName("The server can't be reached through this machine's network address")
    void notReachableFromNetwork() throws IOException {
        InetAddress networkAddress = null;

        for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                continue;
            }

            for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
                if (address instanceof Inet4Address) {
                    networkAddress = address;
                }
            }
        }

        assumeTrue(networkAddress != null, "This machine has no network address to try");

        try (OAuthServer server = OAuthServer.loopback()) {
            server.start(STATE);

            InetSocketAddress target = new InetSocketAddress(networkAddress, server.getPort());

            assertThrows(IOException.class, () -> {
                try (Socket socket = new Socket()) {
                    socket.connect(target, 2000);
                }
            });
        }
    }

    @Test
    @DisplayName("Builder settings out of range are refused")
    void builderMistakesRefused() {
        assertThrows(IllegalArgumentException.class, () -> OAuthServer.builder().port(70000));
        assertThrows(IllegalArgumentException.class, () -> OAuthServer.builder().path("callback"));
        assertThrows(IllegalArgumentException.class, () -> OAuthServer.builder().path("/call back"));
        assertThrows(IllegalArgumentException.class, () -> OAuthServer.builder().path("/callback?x=1"));
        assertThrows(IllegalArgumentException.class, () -> OAuthServer.builder().successMessage(" "));
    }
}
