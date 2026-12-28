package com.ershein.web;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MovedSiteTest {

    @Test
    @DisplayName("Only the old address (or ERSHEIN_MOVED_TO) forwards; every other server is the real site")
    void target() {
        assertNull(MovedSite.target(null, null));
        assertNull(MovedSite.target(" ", "someone-else.up.railway.app"));
        assertEquals("https://ershein.duckdns.org", MovedSite.target(null, "ershein-production.up.railway.app"));
        assertEquals("https://new.example", MovedSite.target("https://new.example/", null));
        assertThrows(IllegalArgumentException.class, () -> MovedSite.target("http://new.example", null));
    }

    @Test
    @DisplayName("Pages go to the same page on the new site, and the path can't change the site")
    void forwards() throws Exception {
        HttpServer s = MovedSite.start(0, "https://new.example");
        try (HttpClient c = HttpClient.newHttpClient()) {
            String base = "http://localhost:" + s.getAddress().getPort();
            assertEquals("https://new.example/goals?x=1", get(c, base + "/goals?x=1").headers().firstValue("Location").orElse(""));
            String tricky = get(c, base + "//evil.example/a").headers().firstValue("Location").orElse("https://new.example/");
            assertTrue(tricky.startsWith("https://new.example/"), tricky);
            assertEquals(301, get(c, base + "/").statusCode());
            assertEquals(200, get(c, base + "/api/health").statusCode());
            assertEquals(410, get(c, base + "/api/me").statusCode());
            assertTrue(get(c, base + "/sw.js").body().contains("unregister"));
        } finally {
            s.stop(0);
        }
    }

    private static HttpResponse<String> get(HttpClient c, String url) throws Exception {
        return c.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
