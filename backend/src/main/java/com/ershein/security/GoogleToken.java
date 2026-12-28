package com.ershein.security;

import com.ershein.exception.ValidationException;
import com.ershein.util.Env;
import com.ershein.web.Json;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Checks the ID token that Google's button gives the browser: signed by Google (RS256), made for this app, not
 * expired, not used before. Needs only the public client id; there is no secret to keep.
 */
public class GoogleToken {

    /** ownsEmail: Google itself runs this mailbox (Gmail or a Google Workspace), so it is proof of owning it. */
    public record Identity(String sub, String email, boolean ownsEmail, String name, long issuedAt) {
    }

    /** Where Google's public keys come from (a test passes its own). */
    public interface Keys {
        Map<String, PublicKey> load() throws Exception;
    }

    private static final String CERTS = "https://www.googleapis.com/oauth2/v3/certs";
    private static final long KEYS_MILLIS = 60 * 60_000L;
    private static final long RETRY_MILLIS = 60_000L;
    private static final long SKEW_MILLIS = 60_000L;

    private final String clientId;
    private final Keys source;
    private final Map<String, Long> used = new ConcurrentHashMap<>();
    private Map<String, PublicKey> keys = Map.of();
    private long loadedAt;

    public GoogleToken(String clientId, Keys source) {
        this.clientId = clientId == null || clientId.isBlank() ? null : clientId.trim();
        this.source = source;
    }

    public static GoogleToken fromEnv() {
        return new GoogleToken(Env.get("GOOGLE_CLIENT_ID"), GoogleToken::download);
    }

    public String clientId() {
        return clientId;
    }

    public Identity verify(String credential) {
        if (clientId == null) {
            throw new ValidationException("GOOGLE_OFF", "Google sign-in isn't set up on this server.");
        }
        try {
            String[] p = credential == null || credential.length() > 8000 ? new String[0] : credential.split("\\.", -1);
            if (p.length != 3) {
                throw bad();
            }
            Map<?, ?> head = part(p[0]);
            if (!"RS256".equals(head.get("alg"))) {
                throw bad();
            }
            PublicKey key = key(String.valueOf(head.get("kid")));
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initVerify(key);
            s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
            if (!s.verify(Base64.getUrlDecoder().decode(p[2]))) {
                throw bad();
            }
            Map<?, ?> t = part(p[1]);
            long now = System.currentTimeMillis();
            long exp = number(t.get("exp")) * 1000;
            long iat = number(t.get("iat")) * 1000;
            Object iss = t.get("iss");
            if (!clientId.equals(t.get("aud"))
                    || !("https://accounts.google.com".equals(iss) || "accounts.google.com".equals(iss))) {
                throw bad();
            }
            if (now > exp + SKEW_MILLIS || iat > now + SKEW_MILLIS) {
                throw new ValidationException("GOOGLE_EXPIRED", "Google sign-in expired. Try again.");
            }
            String sub = text(t.get("sub"));
            String email = text(t.get("email"));
            if (sub == null || email == null || !email.contains("@") || !"true".equals(String.valueOf(t.get("email_verified")))) {
                throw new ValidationException("GOOGLE_EMAIL", "This Google account has no confirmed e-mail.");
            }
            used.values().removeIf(until -> until < now);
            if (used.putIfAbsent(Hashing.sha256(p[0] + "." + p[1]), exp + 2 * SKEW_MILLIS) != null) {
                throw new ValidationException("GOOGLE_EXPIRED", "Google sign-in expired. Try again.");
            }
            email = email.toLowerCase(java.util.Locale.ROOT);
            boolean owns = email.endsWith("@gmail.com") || email.endsWith("@googlemail.com") || text(t.get("hd")) != null;
            return new Identity(sub, email, owns, text(t.get("name")), iat);
        } catch (ValidationException e) {
            throw e;
        } catch (java.io.IOException e) {
            System.err.println("[google] " + e.getMessage());
            throw new ValidationException("GOOGLE_DOWN", "Couldn't reach Google. Try again in a minute.");
        } catch (Exception e) {
            throw bad();
        }
    }

    /** A password nobody knows, for accounts that only use Google. */
    public static String randomSecret() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private synchronized PublicKey key(String kid) throws Exception {
        long now = System.currentTimeMillis();
        long age = now - loadedAt;
        if (loadedAt == 0 || age > KEYS_MILLIS || (!keys.containsKey(kid) && age > RETRY_MILLIS)) {
            try {
                keys = source.load();
                loadedAt = now;
            } catch (Exception e) {
                if (!keys.containsKey(kid)) {
                    throw e instanceof java.io.IOException ? e : new java.io.IOException(e);
                }
            }
        }
        PublicKey k = keys.get(kid);
        if (k == null) {
            throw bad();
        }
        return k;
    }

    private static Map<String, PublicKey> download() throws Exception {
        HttpResponse<String> r = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()
                .send(HttpRequest.newBuilder(URI.create(CERTS)).timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) {
            throw new java.io.IOException("Google keys: " + r.statusCode());
        }
        Map<String, PublicKey> out = new HashMap<>();
        for (Object o : (List<?>) ((Map<?, ?>) Json.parse(r.body())).get("keys")) {
            Map<?, ?> k = (Map<?, ?>) o;
            if ("RSA".equals(k.get("kty"))) {
                out.put(String.valueOf(k.get("kid")), KeyFactory.getInstance("RSA").generatePublic(
                        new RSAPublicKeySpec(big(k.get("n")), big(k.get("e")))));
            }
        }
        return out;
    }

    private static BigInteger big(Object v) {
        return new BigInteger(1, Base64.getUrlDecoder().decode(String.valueOf(v)));
    }

    private static Map<?, ?> part(String b64) {
        return (Map<?, ?>) Json.parse(new String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8));
    }

    private static long number(Object o) {
        return ((Number) o).longValue();
    }

    private static String text(Object o) {
        return o == null || o.toString().isBlank() ? null : o.toString();
    }

    private static ValidationException bad() {
        return new ValidationException("GOOGLE_FAILED", "Google sign-in didn't work. Try again.");
    }
}
