package io.github.andruid929.leutils.api.oauth;

import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import static io.github.andruid929.leutils.stringutil.StringFormatter.interpolate;

/**
 * A PKCE pair (RFC 7636): a random code verifier, kept by the program, and the challenge derived from it, sent with the
 * authorization request. The verifier is sent later with the token request, which proves that the program asking for
 * the tokens is the one that started the login, so a code stolen on the way back is useless on its own.
 * <p>
 * The challenge always uses the {@code S256} method. The {@code plain} method sends the verifier itself as the
 * challenge, which gives up that protection, so it isn't offered.
 *
 * @author Andrew Jones
 * @since 5.2.0
 */
public final class PKCE {

    /**
     * The challenge method, sent as {@code code_challenge_method}.
     */
    public static final String CHALLENGE_METHOD = "S256";

    private final String verifier;

    private final String challenge;

    private PKCE(@NotNull String verifier) {
        this.verifier = verifier;
        this.challenge = challengeFor(verifier);
    }

    /**
     * Makes a new pair with a random 43-character verifier. Use a new pair for every login.
     *
     * @return the new pair.
     */
    public static @NotNull PKCE generate() {
        return new PKCE(RandomTokens.newToken());
    }

    /**
     * Makes the pair for a known verifier, such as the example in RFC 7636, Appendix B.
     *
     * @param verifier the code verifier.
     * @return the pair.
     */
    static @NotNull PKCE fromVerifier(@NotNull String verifier) {
        return new PKCE(verifier);
    }

    private static @NotNull String challengeFor(@NotNull String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));

            return RandomTokens.encode(hash);

        } catch (NoSuchAlgorithmException e) {
            //Every Java platform is required to support SHA-256
            throw new IllegalStateException("SHA-256 isn't available", e);
        }
    }

    /**
     * Get the code verifier, to send as {@code code_verifier} with the token request. Keep it secret until then.
     *
     * @return the code verifier.
     */
    public @NotNull String getVerifier() {
        return verifier;
    }

    /**
     * Get the code challenge, to send as {@code code_challenge} with the authorization request.
     *
     * @return the code challenge.
     */
    public @NotNull String getChallenge() {
        return challenge;
    }

    /**
     * Leaves out the verifier, so logging the pair never reveals it.
     *
     * @return a description of the pair with the challenge only.
     */
    @Override
    public String toString() {
        interpolate("PKCE[challenge={}, method={}, verifier=<hidden>]", challenge, CHALLENGE_METHOD);

        return "PKCE[challenge=" + challenge + ", method=" + CHALLENGE_METHOD + ", verifier=<hidden>]";
    }
}
