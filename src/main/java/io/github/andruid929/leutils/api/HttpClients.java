package io.github.andruid929.leutils.api;

import org.jetbrains.annotations.NotNull;

import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * One shared {@link HttpClient} for the whole program, so every request reuses the same connections and threads.
 * <p>
 * The client connects with a 10-second timeout and follows redirects, except from HTTPS to HTTP. It sets no timeout
 * for the whole request, so give each request its own with {@link java.net.http.HttpRequest.Builder#timeout}, or a
 * server that stops answering keeps it waiting forever.
 * <p>
 * Its threads are daemon threads, so the program can exit without calling {@link #close()}.
 *
 * @author Andrew Jones
 * @since 5.2.0
 */
public final class HttpClients {

    private static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(5);

    /**
     * The executor running the client's tasks, or {@code null} once closed. Guarded by {@code HttpClients.class}.
     */
    private static ExecutorService executor;

    /**
     * The shared client, or {@code null} once closed. Guarded by {@code HttpClients.class}.
     */
    private static HttpClient client;

    private HttpClients() {
        //Utility classes cannot be instantiated
    }

    /**
     * Gets the shared client, creating it on the first call and again on the first call after {@link #close()}.
     * <p>
     * Call this each time a request is sent rather than keeping the result: a client obtained before
     * {@code close()} no longer works, and on Java 11 its requests hang instead of failing, even with a timeout.
     *
     * @return the shared client.
     */
    public static synchronized @NotNull HttpClient get() {
        if (client == null) {
            executor = Executors.newCachedThreadPool(runnableTask -> {
                var thread = new Thread(runnableTask, "http-client-worker");
                thread.setDaemon(true);

                return thread;
            });

            client = HttpClient.newBuilder()
                    .executor(executor)
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(Redirect.NORMAL)
                    .build();
        }

        return client;
    }

    /**
     * Shuts down the shared client's threads, waiting up to {@code timeout} for requests in progress to finish before
     * stopping them. The next {@link #get()} creates a new client.
     * <p>
     * This affects every part of the program using the shared client, so only the application should call it, once
     * it's done with HTTP, such as in a {@code finally} at the end of {@code main}, never a library. Requests still
     * running on other threads when the timeout ends fail. Calling it again before {@code get()} does nothing.
     *
     * @param timeout how long to wait for requests in progress.
     */
    public static void close(@NotNull Duration timeout) {
        ExecutorService closing;

        synchronized (HttpClients.class) {
            closing = executor;

            executor = null;
            client = null;
        }

        if (closing == null) {
            return;
        }

        //Shut down outside the lock, so a get() from another thread isn't kept waiting for the timeout
        closing.shutdown();

        try {

            if (!closing.awaitTermination(timeout.toNanos(), TimeUnit.NANOSECONDS)) {
                closing.shutdownNow();
            }

        } catch (InterruptedException ignored) {
            closing.shutdownNow();

            Thread.currentThread().interrupt();
        }
    }

    /**
     * Shuts down the shared client's threads, waiting up to 5 seconds for requests in progress to finish.
     *
     * @see #close(Duration)
     */
    public static void close() {
        close(DEFAULT_CLOSE_TIMEOUT);
    }
}
