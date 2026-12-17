package io.github.andruid929.leutils.api.oauth;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

class AuthorizationRequestTest {

    private static final URI GOOGLE = URI.create("https://accounts.google.com/o/oauth2/v2/auth");

    private static final String CLIENT_ID = "123456789-abc.apps.googleusercontent.com";

    private static final URI REDIRECT = URI.create("http://127.0.0.1:53682/callback");

    /**
     * Reads a query back the way a provider does, so the tests check what arrives rather than how it's spelled.
     */
    private static Map<String, String> parametersOf(URI uri) {
        Map<String, String> parameters = new HashMap<>();

        for (String pair : uri.getRawQuery().split("&")) {
            int equals = pair.indexOf('=');

            String name = URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);

            assertNull(parameters.put(name, value), "Parameter " + name + " is repeated");
        }

        return parameters;
    }

    @Test
    @DisplayName("The URL carries every parameter the code flow with PKCE needs")
    void urlCarriesFlowParameters() {
        AuthorizationRequest request = AuthorizationRequest.builder(GOOGLE, CLIENT_ID)
                .redirectUri(REDIRECT)
                .scopes("openid", "email", "https://www.googleapis.com/auth/drive.file")
                .parameter("access_type", "offline")
                .build();

        URI uri = request.toUri();
        Map<String, String> parameters = parametersOf(uri);

        assertEquals("accounts.google.com", uri.getHost());
        assertEquals("/o/oauth2/v2/auth", uri.getPath());

        assertEquals("code", parameters.get("response_type"));
        assertEquals(CLIENT_ID, parameters.get("client_id"));
        assertEquals(REDIRECT.toString(), parameters.get("redirect_uri"));
        assertEquals("openid email https://www.googleapis.com/auth/drive.file", parameters.get("scope"));
        assertEquals(request.getState(), parameters.get("state"));
        assertEquals(request.getPkce().getChallenge(), parameters.get("code_challenge"));
        assertEquals("S256", parameters.get("code_challenge_method"));
        assertEquals("offline", parameters.get("access_type"));
        assertEquals(8, parameters.size());

        //The verifier is the secret half and must never be in the URL
        assertFalse(uri.toString().contains(request.getPkce().getVerifier()));
        assertEquals(REDIRECT, request.getRedirectUri());
    }

    @Test
    @DisplayName("A value holding & or = stays one value instead of adding parameters")
    void valuesAreEncoded() {
        AuthorizationRequest request = AuthorizationRequest.builder(GOOGLE, CLIENT_ID)
                .redirectUri(REDIRECT)
                .parameter("login_hint", "a&state=forged b")
                .build();

        Map<String, String> parameters = parametersOf(request.toUri());

        assertEquals("a&state=forged b", parameters.get("login_hint"));
        assertEquals(request.getState(), parameters.get("state"));
    }

    @Test
    @DisplayName("An endpoint's own query, such as a tenant, is kept")
    void endpointQueryIsKept() {
        URI endpoint = URI.create("https://login.example.com/oauth2/authorize?tenant=contoso");

        AuthorizationRequest request = AuthorizationRequest.builder(endpoint, CLIENT_ID)
                .redirectUri(REDIRECT)
                .build();

        Map<String, String> parameters = parametersOf(request.toUri());

        assertEquals("contoso", parameters.get("tenant"));
        assertEquals("code", parameters.get("response_type"));
        assertTrue(request.toUri().toString().startsWith(endpoint + "&"));
    }

    @Test
    @DisplayName("No scope parameter is sent when no scopes are given")
    void noScopes() {
        AuthorizationRequest request = AuthorizationRequest.builder(GOOGLE, CLIENT_ID).redirectUri(REDIRECT).build();

        assertFalse(parametersOf(request.toUri()).containsKey("scope"));
    }

    @Test
    @DisplayName("Every request gets its own state and PKCE pair")
    void eachRequestIsNew() {
        AuthorizationRequest.Builder builder = AuthorizationRequest.builder(GOOGLE, CLIENT_ID).redirectUri(REDIRECT);

        AuthorizationRequest first = builder.build();
        AuthorizationRequest second = builder.build();

        assertNotEquals(first.getState(), second.getState());
        assertNotEquals(first.getPkce().getVerifier(), second.getPkce().getVerifier());
        assertTrue(first.getState().matches("[A-Za-z0-9_-]{43}"), first.getState());
    }

    @Test
    @DisplayName("Parameters the request sets itself can't be replaced")
    void reservedParametersRefused() {
        AuthorizationRequest.Builder builder = AuthorizationRequest.builder(GOOGLE, CLIENT_ID);

        for (String name : new String[]{"state", "code_challenge", "code_challenge_method", "redirect_uri",
                "client_id", "response_type", "scope"}) {
            assertThrows(IllegalArgumentException.class, () -> builder.parameter(name, "x"), name);
        }
    }

    @Test
    @DisplayName("A plain-HTTP endpoint is only accepted on this machine")
    void httpOnlyOnThisMachine() {
        assertThrows(IllegalArgumentException.class,
                () -> AuthorizationRequest.builder(URI.create("http://accounts.google.com/auth"), CLIENT_ID));

        //Looks like a loopback address, but is a name anyone can register
        assertThrows(IllegalArgumentException.class,
                () -> AuthorizationRequest.builder(URI.create("http://127.0.0.1.example.com/auth"), CLIENT_ID));

        assertDoesNotThrow(() -> AuthorizationRequest.builder(URI.create("http://127.0.0.1:8080/auth"), CLIENT_ID));
        assertDoesNotThrow(() -> AuthorizationRequest.builder(URI.create("http://localhost:8080/auth"), CLIENT_ID));
        assertDoesNotThrow(() -> AuthorizationRequest.builder(URI.create("http://[::1]:8080/auth"), CLIENT_ID));
    }

    @Test
    @DisplayName("Mistakes in building are refused with a message")
    void buildMistakesRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> AuthorizationRequest.builder(URI.create("https://example.com/auth#top"), CLIENT_ID));
        assertThrows(IllegalArgumentException.class, () -> AuthorizationRequest.builder(GOOGLE, " "));
        assertThrows(IllegalStateException.class, () -> AuthorizationRequest.builder(GOOGLE, CLIENT_ID).build());
        assertThrows(IllegalArgumentException.class,
                () -> AuthorizationRequest.builder(GOOGLE, CLIENT_ID).scopes("openid email"));
    }
}
