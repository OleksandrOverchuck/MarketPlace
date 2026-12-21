package pl.jollycart.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class OriginPolicyTest {

    private static final String SELF = "https://jollycart.example.com";
    private static final List<String> ALLOWED = List.of("http://localhost:5500");

    @Test
    void checksStateChangingApiRequests() {
        assertTrue(OriginPolicy.isChecked("POST", "/api/offers"));
        assertTrue(OriginPolicy.isChecked("put", "/api/users/me"));
        assertTrue(OriginPolicy.isChecked("DELETE", "/api/offers/1"));
    }

    @Test
    void skipsSafeMethodsNonApiPathsAndStripeWebhook() {
        assertFalse(OriginPolicy.isChecked("GET", "/api/offers"));
        assertFalse(OriginPolicy.isChecked("OPTIONS", "/api/offers"));
        assertFalse(OriginPolicy.isChecked("POST", "/login"));
        assertFalse(OriginPolicy.isChecked("POST", "/api/payments/webhook"));
    }

    @Test
    void allowsAllowedFrontendOrigin() {
        assertTrue(OriginPolicy.isAllowed("http://localhost:5500", null, SELF, ALLOWED));
    }

    @Test
    void allowsSameOrigin() {
        assertTrue(OriginPolicy.isAllowed(SELF, null, SELF, ALLOWED));
    }

    @Test
    void rejectsForeignOrigin() {
        assertFalse(OriginPolicy.isAllowed("https://evil.example.org", null, SELF, ALLOWED));
    }

    @Test
    void rejectsSameHostWithDifferentPort() {
        assertFalse(OriginPolicy.isAllowed("http://localhost:9999", null, SELF, ALLOWED));
    }

    @Test
    void rejectsNullOriginString() {
        assertFalse(OriginPolicy.isAllowed("null", null, SELF, ALLOWED));
    }

    @Test
    void fallsBackToRefererWhenOriginMissing() {
        assertTrue(OriginPolicy.isAllowed(null, "http://localhost:5500/pages/offer.html", SELF, ALLOWED));
        assertFalse(OriginPolicy.isAllowed("", "https://evil.example.org/x", SELF, ALLOWED));
    }

    @Test
    void originTakesPrecedenceOverReferer() {
        assertFalse(OriginPolicy.isAllowed(
                "https://evil.example.org", "http://localhost:5500/", SELF, ALLOWED));
    }

    @Test
    void allowsRequestsWithoutOriginAndReferer() {
        assertTrue(OriginPolicy.isAllowed(null, null, SELF, ALLOWED));
        assertTrue(OriginPolicy.isAllowed("  ", "  ", SELF, ALLOWED));
    }

    @Test
    void normalizeLowercasesAndDropsDefaultPorts() {
        assertEquals("https://example.com", OriginPolicy.normalize("HTTPS://Example.COM:443/path"));
        assertEquals("http://example.com", OriginPolicy.normalize("http://example.com:80"));
        assertEquals("http://localhost:5500", OriginPolicy.normalize(" http://localhost:5500 "));
    }

    @Test
    void normalizeReturnsNullForUnreadableValues() {
        assertNull(OriginPolicy.normalize(null));
        assertNull(OriginPolicy.normalize("null"));
        assertNull(OriginPolicy.normalize("not a url"));
    }
}
