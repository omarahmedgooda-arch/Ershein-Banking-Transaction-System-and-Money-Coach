package com.ershein.security;

import com.ershein.exception.ValidationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Google does not allow signing in inside an Android app's web view, so the app opens the phone's browser for it and
 * gets the answer back here, the way OAuth does with PKCE:
 * <ol>
 *   <li>the app keeps a secret and sends only its hash; it gets an id;</li>
 *   <li>the browser page signs in with Google and leaves the signed answer under that id; it gets a one-time code and
 *       opens the app with it;</li>
 *   <li>the app shows the code <b>and</b> its secret, and gets the answer once.</li>
 * </ol>
 * The code only reaches the phone where the person signed in and is useless without the secret, so a link sent by a
 * stranger can't take over a login, and another app that catches the link gets nothing.
 */
public class AppHandoff {

    private static final long LIFE_MILLIS = 5 * 60_000L;
    private static final int MOST = 2000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final class Wait {
        final String challenge;
        final long until;
        String codeHash;
        String credential;

        Wait(String challenge, long until) {
            this.challenge = challenge;
            this.until = until;
        }
    }

    private final Map<String, Wait> waiting = new ConcurrentHashMap<>();

    /** challenge: SHA-256 of the app's secret, in hex. */
    public String start(String challenge) {
        if (challenge == null || !challenge.matches("[0-9a-f]{64}")) {
            throw new ValidationException("Couldn't start signing in. Try again.");
        }
        long now = System.currentTimeMillis();
        waiting.values().removeIf(w -> w.until < now);
        if (waiting.size() >= MOST) {
            throw new ValidationException("TOO_MANY", "Too many requests. Wait a minute and try again.");
        }
        String id = random();
        waiting.put(id, new Wait(challenge, now + LIFE_MILLIS));
        return id;
    }

    /** The browser leaves Google's answer. It is checked later, where the app uses it. Returns the one-time code. */
    public String leave(String id, String credential) {
        if (credential == null || credential.length() > 8000 || credential.split("\\.", -1).length != 3) {
            throw expired();
        }
        Wait w = find(id);
        synchronized (w) {
            if (w.credential != null) {
                throw expired(); // one sign-in per request
            }
            String code = random();
            w.codeHash = Hashing.sha256(code);
            w.credential = credential;
            return code;
        }
    }

    /** The app takes the answer, once. A wrong try ends the request. */
    public String take(String id, String code, String secret) {
        Wait w = find(id);
        waiting.remove(id, w);
        synchronized (w) {
            if (w.credential == null || !same(w.codeHash, code) || !same(w.challenge, secret)) {
                throw expired();
            }
            return w.credential;
        }
    }

    private Wait find(String id) {
        Wait w = id == null ? null : waiting.get(id);
        if (w == null || w.until < System.currentTimeMillis()) {
            throw expired();
        }
        return w;
    }

    private static boolean same(String hash, String plain) {
        return plain != null && MessageDigest.isEqual(hash.getBytes(StandardCharsets.US_ASCII),
                Hashing.sha256(plain).getBytes(StandardCharsets.US_ASCII));
    }

    private static String random() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static ValidationException expired() {
        return new ValidationException("HANDOFF_EXPIRED", "This sign-in expired. Start again from the app.");
    }
}
