package com.ershein.security;

import com.ershein.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AppHandoffTest {

    private final AppHandoff h = new AppHandoff();
    private final String secret = "a secret only the app has";
    private final String challenge = Hashing.sha256(secret);

    @Test
    @DisplayName("The app gets the answer once, with the code and its secret")
    void once() {
        String id = h.start(challenge);
        String code = h.leave(id, "a.b.c");
        assertEquals("a.b.c", h.take(id, code, secret));
        assertThrows(ValidationException.class, () -> h.take(id, code, secret));
    }

    @Test
    @DisplayName("Without the code, or without the secret, there is nothing to take, and the request ends")
    void needsBoth() {
        String a = h.start(challenge);
        String code = h.leave(a, "a.b.c");
        assertThrows(ValidationException.class, () -> h.take(a, code, "a guess"));
        assertThrows(ValidationException.class, () -> h.take(a, code, secret));
        String b = h.start(challenge);
        h.leave(b, "a.b.c");
        assertThrows(ValidationException.class, () -> h.take(b, null, secret));
        String c = h.start(challenge);
        assertThrows(ValidationException.class, () -> h.take(c, "x", secret)); // nobody signed in yet
    }

    @Test
    @DisplayName("Bad starts, unknown ids, junk and a second sign-in are refused")
    void refuses() {
        assertThrows(ValidationException.class, () -> h.start("abc"));
        assertThrows(ValidationException.class, () -> h.leave("nope", "a.b.c"));
        String id = h.start(challenge);
        assertThrows(ValidationException.class, () -> h.leave(id, "junk"));
        h.leave(id, "a.b.c");
        assertThrows(ValidationException.class, () -> h.leave(id, "d.e.f"));
    }
}
