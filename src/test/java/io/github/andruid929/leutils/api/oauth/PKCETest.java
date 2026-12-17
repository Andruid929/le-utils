package io.github.andruid929.leutils.api.oauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PKCETest {

    @Test
    @DisplayName("The challenge matches the worked example in RFC 7636, Appendix B")
    void challengeMatchesRfcExample() {
        PKCE pkce = PKCE.fromVerifier("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk");

        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", pkce.getChallenge());
    }

    @Test
    @DisplayName("A generated verifier is 43 URL-safe characters, and its challenge is derived from it")
    void generatedPairIsValid() {
        PKCE pkce = PKCE.generate();

        //RFC 7636 allows 43 to 128 unreserved characters; base64url never needs encoding in a URL
        assertTrue(pkce.getVerifier().matches("[A-Za-z0-9_-]{43}"), pkce.getVerifier());
        assertEquals(PKCE.fromVerifier(pkce.getVerifier()).getChallenge(), pkce.getChallenge());
        assertEquals("S256", PKCE.CHALLENGE_METHOD);
    }

    @Test
    @DisplayName("Every generated pair is different")
    void generatedPairsDiffer() {
        assertNotEquals(PKCE.generate().getVerifier(), PKCE.generate().getVerifier());
    }

    @Test
    @DisplayName("Logging a pair never shows the verifier")
    void toStringHidesVerifier() {
        PKCE pkce = PKCE.generate();

        assertFalse(pkce.toString().contains(pkce.getVerifier()));
        assertTrue(pkce.toString().contains(pkce.getChallenge()));
    }
}
