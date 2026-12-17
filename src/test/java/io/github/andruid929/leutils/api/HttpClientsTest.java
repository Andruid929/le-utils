package io.github.andruid929.leutils.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

//On Java 11 a closed client's requests hang even with a request timeout, so this fails such a test instead
@Timeout(30)
class HttpClientsTest {

    private static HttpServer server;

    private static URI serverUri;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);

        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });

        server.start();

        serverUri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @AfterEach
    void closeClient() {
        HttpClients.close();
    }

    /**
     * Sends a request to the test server. The request timeout only covers a live client: a closed one hangs on Java
     * 11 regardless, which the class's {@link Timeout} catches.
     */
    private static int send(HttpClient client) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(serverUri)
                .version(HttpClient.Version.HTTP_1_1)
                .timeout(Duration.ofSeconds(5))
                .build();

        return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    @DisplayName("Every get() before a close returns the same client")
    void getReturnsSharedClient() {
        assertSame(HttpClients.get(), HttpClients.get());
    }

    @Test
    @DisplayName("A get() after close returns a new client that can send requests")
    void getAfterCloseRevivesClient() throws IOException, InterruptedException {
        HttpClient first = HttpClients.get();

        //The documented pattern: use the client, then close it in a finally
        try {
            assertEquals(204, send(first));
        } finally {
            HttpClients.close();
        }

        //A later part of the program needs HTTP again
        HttpClient second = HttpClients.get();

        assertNotSame(first, second);
        assertEquals(204, send(second));
    }

    @Test
    @DisplayName("Closing twice, or before any get(), does nothing")
    void closeIsSafeToRepeat() {
        assertDoesNotThrow(() -> {
            HttpClients.close();
            HttpClients.get();
            HttpClients.close();
            HttpClients.close(Duration.ZERO);
        });
    }
}
