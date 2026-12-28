package com.ershein.service;

import com.ershein.db.Database;
import com.ershein.exception.BankException;
import com.ershein.model.User;
import com.ershein.security.GoogleToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Continue with Google: only tokens Google signed for this app get in, and nobody gets into someone else's account. */
class GoogleSignInTest {

    private static final String APP = "app-id.apps.googleusercontent.com";
    private static int serial;

    private File dbFile;
    private KeyPair google;
    private Bank bank;

    @BeforeEach
    void setUp() throws Exception {
        google = keys();
        dbFile = File.createTempFile("ershein-google", ".db");
        bank = new Bank(Database.init("jdbc:sqlite:" + dbFile.getAbsolutePath()),
                new GoogleToken(APP, () -> Map.of("k1", google.getPublic())));
    }

    @AfterEach
    void tearDown() {
        for (String ext : new String[] {"", "-wal", "-shm"}) {
            new File(dbFile.getPath() + ext).delete();
        }
    }

    private static KeyPair keys() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        return g.generateKeyPair();
    }

    private String token(String sub, String email) {
        return token(google, "RS256", APP, "https://accounts.google.com", sub, email, true, 0, 3600);
    }

    private static String token(KeyPair k, String alg, String aud, String iss, String sub, String email, boolean verified,
                                long issuedAgo, long livesFor) {
        try {
            long iat = System.currentTimeMillis() / 1000 - issuedAgo;
            String body = b64("{\"alg\":\"" + alg + "\",\"kid\":\"k1\"}") + "." + b64("{\"iss\":\"" + iss + "\",\"aud\":\"" + aud
                    + "\",\"sub\":\"" + sub + "\",\"email\":\"" + email + "\",\"email_verified\":" + verified
                    + ",\"name\":\"عمر أحمد\",\"iat\":" + iat + ",\"exp\":" + (iat + livesFor) + ",\"jti\":\"" + (serial++) + "\"}");
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initSign(k.getPrivate());
            s.update(body.getBytes(StandardCharsets.US_ASCII));
            return body + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(s.sign());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String code(org.junit.jupiter.api.function.Executable e) {
        return assertThrows(BankException.class, e).getCode();
    }

    @Test
    @DisplayName("The first time opens an account with no phone; the next time is the same account")
    void opensThenLogsIn() {
        User u = bank.google.signIn(token("1", "Omar.Ahmed@gmail.com"));
        assertEquals("omar.ahmed", u.getUsername());
        assertEquals("عمر أحمد", u.getFullName());
        assertNull(bank.auth.me(u.getId()).getPhone());
        assertTrue(bank.google.noPassword(u.getId()));
        assertFalse(bank.telegram.phoneCheckPending(u.getId()));
        assertEquals(u.getId(), bank.google.signIn(token("1", "new-address@gmail.com")).getId());
    }

    @Test
    @DisplayName("Two people with no phone and the same e-mail name both fit")
    void twoWithoutPhone() {
        User a = bank.google.signIn(token("1", "sara@gmail.com"));
        User b = bank.google.signIn(token("2", "sara@school.edu.eg"));
        assertNotEquals(a.getId(), b.getId());
        assertEquals("sara2", b.getUsername());
    }

    @Test
    @DisplayName("Forged, foreign, old, unconfirmed and repeated tokens are refused")
    void refusesBadTokens() throws Exception {
        String iss = "https://accounts.google.com";
        assertEquals("GOOGLE_FAILED", code(() -> bank.google.signIn(token(keys(), "RS256", APP, iss, "1", "a@gmail.com", true, 0, 3600))));
        assertEquals("GOOGLE_FAILED", code(() -> bank.google.signIn(token(google, "none", APP, iss, "1", "a@gmail.com", true, 0, 3600))));
        assertEquals("GOOGLE_FAILED", code(() -> bank.google.signIn(token(google, "RS256", "other-app", iss, "1", "a@gmail.com", true, 0, 3600))));
        assertEquals("GOOGLE_FAILED", code(() -> bank.google.signIn(token(google, "RS256", APP, "https://evil.example", "1", "a@gmail.com", true, 0, 3600))));
        assertEquals("GOOGLE_EXPIRED", code(() -> bank.google.signIn(token(google, "RS256", APP, iss, "1", "a@gmail.com", true, 7200, 3600))));
        assertEquals("GOOGLE_EMAIL", code(() -> bank.google.signIn(token(google, "RS256", APP, iss, "1", "a@gmail.com", false, 0, 3600))));
        for (String junk : new String[] {null, "", "a.b.c", "x", "e30.e30.e30"}) {
            assertEquals("GOOGLE_FAILED", code(() -> bank.google.signIn(junk)));
        }
        String once = token("1", "a@gmail.com");
        bank.google.signIn(once);
        assertEquals("GOOGLE_EXPIRED", code(() -> bank.google.signIn(once)));
    }

    @Test
    @DisplayName("An account whose e-mail was never checked is not handed over; its person links Google with the password")
    void oldAccountNeedsPassword() {
        User old = bank.auth.register("Old User", "old.user@gmail.com", "01012345678", "old.user", "Passw0rd1");
        assertEquals("GOOGLE_LINK_FIRST", code(() -> bank.google.signIn(token("9", "olduser@gmail.com"))));
        assertEquals("WRONG_PASSWORD", code(() -> bank.google.link(old.getId(), token("9", "olduser@gmail.com"), "nope")));
        bank.google.link(old.getId(), token("9", "olduser@gmail.com"), "Passw0rd1");
        assertEquals(old.getId(), bank.google.signIn(token("9", "olduser@gmail.com")).getId());
        assertFalse(bank.google.noPassword(old.getId()));
        assertEquals(old.getId(), bank.auth.login("old.user", "Passw0rd1").user().getId());
        User other = bank.auth.register("Other", "other@gmail.com", "01112345678", "other.one", "Passw0rd1");
        assertEquals("GOOGLE_TAKEN", code(() -> bank.google.link(other.getId(), token("9", "olduser@gmail.com"), "Passw0rd1")));
    }

    private void emailCheck(long userId, int verified) {
        bank.db.inTransaction(c -> {
            try (var st = c.createStatement()) {
                st.executeUpdate("INSERT OR REPLACE INTO email_checks (user_id, verified) VALUES (" + userId + ", " + verified + ")");
            }
            return null;
        });
    }

    @Test
    @DisplayName("A confirmed e-mail joins by itself; a squatter's password stops working")
    void sameEmail() {
        User sure = bank.auth.register("Sure", "sure@gmail.com", "01012345678", "sure.one", "Passw0rd1");
        emailCheck(sure.getId(), 1);
        assertEquals(sure.getId(), bank.google.signIn(token("5", "sure@gmail.com")).getId());
        assertEquals(sure.getId(), bank.auth.login("sure.one", "Passw0rd1").user().getId());

        User squat = bank.auth.register("Squatter", "victim@gmail.com", "01112345678", "squat", "Passw0rd1");
        emailCheck(squat.getId(), 0);
        assertEquals(squat.getId(), bank.google.signIn(token("6", "victim@gmail.com")).getId());
        assertEquals("INVALID_CREDENTIALS", code(() -> bank.auth.login("squat", "Passw0rd1")));

        User work = bank.auth.register("Work", "me@company.example", "01212345678", "work.one", "Passw0rd1");
        emailCheck(work.getId(), 1);
        assertEquals("GOOGLE_LINK_FIRST", code(() -> bank.google.signIn(token("7", "me@company.example"))));
    }

    @Test
    @DisplayName("Sensitive changes need the linked Google account, signed in just now")
    void confirmOwner() {
        User u = bank.google.signIn(token("1", "a.person@gmail.com"));
        bank.google.signIn(token("2", "b.person@gmail.com"));
        bank.google.confirmOwner(u.getId(), null, token("1", "a.person@gmail.com"));
        assertEquals("GOOGLE_OTHER", code(() -> bank.google.confirmOwner(u.getId(), null, token("2", "b.person@gmail.com"))));
        assertEquals("GOOGLE_EXPIRED", code(() -> bank.google.confirmOwner(u.getId(), null,
                token(google, "RS256", APP, "https://accounts.google.com", "1", "a.person@gmail.com", true, 900, 3600))));
        assertEquals("WRONG_PASSWORD", code(() -> bank.google.confirmOwner(u.getId(), null, null)));
        bank.pins.setConfirmed(u.getId(), "482915");
        assertTrue(bank.pins.hasPin(u.getId()));
    }

    @Test
    @DisplayName("An account the bank locked stays locked for Google too")
    void bankLock() {
        User u = bank.google.signIn(token("1", "locked@gmail.com"));
        bank.db.inTransaction(c -> {
            u.setLockedUntil(System.currentTimeMillis() + 3650L * 86_400_000L);
            bank.repos.users().updateLoginState(c, u);
            return null;
        });
        assertEquals("USER_LOCKED", code(() -> bank.google.signIn(token("1", "locked@gmail.com"))));
    }

    @Test
    @DisplayName("Telegram adds the confirmed mobile number to an account that has none; a taken number is not added")
    void telegramAddsPhone() {
        bank.auth.register("Owner", "owner@gmail.com", "01112345678", "owner", "Passw0rd1");
        User u = bank.google.signIn(token("1", "new.person@gmail.com"));
        assertTrue(bank.cash.phoneUnverified.test(u.getId()));
        bank.telegram.handle(message(77, "/start " + bank.telegram.testLinkCode(u.getId()), null));
        bank.telegram.handle(message(77, null, "+20 111 234 5678"));
        assertNull(bank.auth.me(u.getId()).getPhone());
        bank.telegram.handle(message(77, null, "+1 555 010 9999"));
        assertNull(bank.auth.me(u.getId()).getPhone());
        bank.telegram.handle(message(77, null, "+20 101 234 5678"));
        assertEquals("01012345678", bank.auth.me(u.getId()).getPhone());
        assertFalse(bank.cash.phoneUnverified.test(u.getId()));
        assertTrue(bank.telegram.phoneVerified(u.getId()));
    }

    private static Map<String, Object> message(long chat, String text, String phone) {
        Map<String, Object> m = new java.util.HashMap<>(Map.of("chat", Map.of("id", chat), "from", Map.of("id", chat)));
        if (text != null) {
            m.put("text", text);
        }
        if (phone != null) {
            m.put("contact", Map.of("user_id", chat, "phone_number", phone));
        }
        return Map.of("message", m);
    }

    @Test
    @DisplayName("A team member uses one account as customer and officer; nobody else can open the console")
    void staff() {
        Bank b = new Bank(bank.db, new GoogleToken(APP, () -> Map.of("k1", google.getPublic())), " Lead.Person@gmail.com, second@gmail.com ");
        Seeder.seed(b, false);
        assertTrue(b.db.read(c -> b.repos.users().findByRole(c, com.ershein.model.Role.ADMIN)).isEmpty());
        assertFalse(b.google.passwordAccounts());
        User lead = b.google.signIn(token("1", "leadperson@gmail.com"));
        User other = b.google.signIn(token("2", "other.person@gmail.com"));
        assertEquals(com.ershein.model.Role.CUSTOMER, lead.getRole());
        var s = b.sessions.create(lead);
        assertFalse(b.staff.mayUseConsole(s));
        b.staff.switchTo(s, true);
        assertTrue(s.isAdmin() && b.staff.mayUseConsole(s));
        assertEquals(java.util.List.of(lead.getId()), b.db.read(b.staff::ids));
        b.staff.switchTo(s, false);
        assertFalse(s.isAdmin());
        var o = b.sessions.create(other);
        assertThrows(BankException.class, () -> b.staff.switchTo(o, true));
        o.adminMode(true); // even if the flag were set, the list decides
        assertFalse(b.staff.mayUseConsole(o));
        // An account that only typed a teammate's address is not staff.
        User fake = b.auth.register("Fake", "second@gmail.com", "01012345678", "fake.one", "Passw0rd1");
        assertFalse(b.staff.isStaff(fake.getId()));
    }

    @Test
    @DisplayName("Customers choose a username; taken and official-looking names are refused")
    void usernames() {
        User a = bank.google.signIn(token("1", "admin.x@gmail.com"));
        assertFalse(a.getUsername().startsWith("admin"));
        User b = bank.google.signIn(token("2", "bb.person@gmail.com"));
        assertEquals("nour.1", bank.staff.rename(bank.repos, a.getId(), "Nour.1").getUsername());
        assertNull(bank.auth.me(a.getId()).getPhone());
        assertEquals("USERNAME_TAKEN", code(() -> bank.staff.rename(bank.repos, b.getId(), "nour.1")));
        assertEquals("USERNAME_TAKEN", code(() -> bank.staff.rename(bank.repos, b.getId(), "Ershein_Support")));
        User c = bank.google.signIn(token("3", "admin.x@company.example"));
        assertNull(bank.auth.me(c.getId()).getPhone());
    }

    @Test
    @DisplayName("Without GOOGLE_CLIENT_ID it is off")
    void off() {
        Bank plain = new Bank(bank.db, new GoogleToken(" ", Map::of));
        assertFalse(plain.google.enabled());
        assertEquals("GOOGLE_OFF", code(() -> plain.google.signIn(token("1", "a@gmail.com"))));
    }
}
