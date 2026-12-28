package com.ershein.web;

import com.ershein.util.Env;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * The site moved to a new address. On the old one the app does nothing but send people to the same page on the new
 * one: no database, no Telegram bot, no reminders, so the two servers never work side by side.
 * Turned on by ERSHEIN_MOVED_TO, and by itself on the first Railway address.
 */
public final class MovedSite {

    private static final String OLD_HOST = "ershein-production.up.railway.app";
    private static final String NEW_SITE = "https://ershein.duckdns.org";

    /** The installed web app on the old address: forget what it kept, and open the new address. */
    private static final String FAREWELL_WORKER = """
            self.addEventListener('install', () => self.skipWaiting());
            self.addEventListener('activate', (e) => e.waitUntil((async () => {
              for (const k of await caches.keys()) await caches.delete(k);
              await self.registration.unregister();
              for (const c of await self.clients.matchAll({ type: 'window' })) c.navigate(c.url).catch(() => {});
            })()));
            """;

    private MovedSite() {
    }

    /** The new address without a slash at the end, or null when this server is the real site. */
    public static String target() {
        return target(Env.get("ERSHEIN_MOVED_TO"), System.getenv("RAILWAY_PUBLIC_DOMAIN"));
    }

    static String target(String movedTo, String publicDomain) {
        String t = movedTo != null && !movedTo.isBlank() ? movedTo.trim()
                : OLD_HOST.equalsIgnoreCase(publicDomain == null ? "" : publicDomain.trim()) ? NEW_SITE : null;
        if (t == null) {
            return null;
        }
        URI u = URI.create(t);
        if (!"https".equals(u.getScheme()) || u.getHost() == null) {
            throw new IllegalArgumentException("ERSHEIN_MOVED_TO must be an https address");
        }
        return "https://" + u.getAuthority();
    }

    public static HttpServer start(int port, String target) throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress(port), 0);
        s.createContext("/", ex -> answer(ex, target));
        s.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        s.start();
        return s;
    }

    private static void answer(HttpExchange ex, String target) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getRawPath();
            var h = ex.getResponseHeaders();
            if ("/api/health".equals(path)) {
                send(ex, 200, "application/json", "{\"status\":\"ok\"}");
            } else if ("/sw.js".equals(path)) {
                h.set("Cache-Control", "no-store");
                send(ex, 200, "text/javascript; charset=utf-8", FAREWELL_WORKER);
            } else if (path != null && path.startsWith("/api/")) {
                send(ex, 410, "application/json; charset=utf-8",
                        "{\"code\":\"MOVED\",\"message\":\"Ershein moved to " + target + "\"}");
            } else {
                String q = ex.getRequestURI().getRawQuery();
                // The target host is fixed, so the path can't send anybody to another site.
                h.set("Location", target + (path == null || !path.startsWith("/") ? "/" : path) + (q == null ? "" : "?" + q));
                ex.sendResponseHeaders(301, -1);
            }
        }
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        boolean head = "HEAD".equals(ex.getRequestMethod());
        ex.sendResponseHeaders(status, head ? -1 : b.length);
        if (!head) {
            ex.getResponseBody().write(b);
        }
    }
}
