package io.github.andruid929.leutils.api.oauth;

import org.jetbrains.annotations.NotNull;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Random values for OAuth, such as the {@code state} and the PKCE code verifier.
 */
final class RandomTokens {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private RandomTokens() {
        //Utility classes cannot be instantiated
    }

    /**
     * Makes a random token of 32 bytes, encoded as base64url without padding: 43 characters from {@code A-Z},
     * {@code a-z}, {@code 0-9}, {@code -} and {@code _}, which are safe in a URL as they are.
     *
     * @return the token.
     */
    static @NotNull String newToken() {
        byte[] bytes = new byte[32];

        RANDOM.nextBytes(bytes);

        return ENCODER.encodeToString(bytes);
    }

    /**
     * Encodes bytes as base64url without padding, the form OAuth uses.
     *
     * @param bytes the bytes to encode.
     * @return the encoded text.
     */
    static @NotNull String encode(byte @NotNull [] bytes) {
        return ENCODER.encodeToString(bytes);
    }
}
