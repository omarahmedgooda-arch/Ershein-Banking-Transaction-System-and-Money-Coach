package com.ershein.service;

import com.ershein.db.Database;
import com.ershein.exception.AccountLockedException;
import com.ershein.exception.NotFoundException;
import com.ershein.exception.ValidationException;
import com.ershein.model.Role;
import com.ershein.model.User;
import com.ershein.security.GoogleToken;
import com.ershein.security.PasswordHasher;
import com.ershein.security.SessionManager;
import com.ershein.util.BankClock;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * "Continue with Google" (on when GOOGLE_CLIENT_ID is set). Google confirms the e-mail, so Ershein sends no codes by
 * e-mail and asks for no phone: a new customer is in with one tap, and adds the mobile number later from Security.
 *
 * <p>A Google account is known by its id ("sub"), never by its e-mail. An account that already exists is only joined
 * to a Google account when both sides have proved the e-mail; otherwise its person logs in with the password and links
 * Google from Security, so nobody gets into an account by owning a similar e-mail.</p>
 */
public class GoogleService {

    /** Accounts locked for longer than this were locked by the bank, not by wrong passwords. */
    private static final long BANK_LOCK = 365L * 86_400_000L;
    private static final long FRESH_MILLIS = 5 * 60_000L;

    private final Database db;
    private final Repositories repos;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SessionManager sessions;
    private final GoogleToken tokens;

    public GoogleService(Database db, Repositories repos, AuditService audit, NotificationService notifications,
                         SessionManager sessions, GoogleToken tokens) {
        this.db = db;
        this.repos = repos;
        this.audit = audit;
        this.notifications = notifications;
        this.sessions = sessions;
        this.tokens = tokens;
        db.inTransaction(c -> {
            try (var st = c.createStatement()) {
                st.execute("CREATE TABLE IF NOT EXISTS google_links (user_id INTEGER PRIMARY KEY REFERENCES users (id), "
                        + "sub TEXT NOT NULL UNIQUE, email TEXT NOT NULL, no_password INTEGER NOT NULL DEFAULT 0, "
                        + "linked_at INTEGER NOT NULL)");
            }
            return null;
        });
    }

    public boolean enabled() {
        return tokens.clientId() != null;
    }

    public String clientId() {
        return enabled() ? tokens.clientId() : "";
    }

    /** Logs in with Google, and opens the account the first time. */
    public User signIn(String credential) {
        GoogleToken.Identity g = tokens.verify(credential);
        boolean[] wipeSessions = {false};
        User user = db.inTransaction(c -> {
            Long known = userFor(c, g.sub());
            if (known != null) {
                User u = repos.users().findById(c, known).orElseThrow(() -> new NotFoundException("User"));
                checkOpen(u);
                audit.append(c, u.getUsername(), "LOGIN", "Logged in with Google");
                return u;
            }
            User same = byEmail(c, g.email());
            if (same == null) {
                return create(c, g);
            }
            checkOpen(same);
            Integer checked = emailCheck(c, same.getId());
            if (same.isAdmin() || !g.ownsEmail() || checked == null || linked(c, same.getId())) {
                throw new ValidationException("GOOGLE_LINK_FIRST",
                        "This e-mail already has an account. Log in with your password, then link Google from Login security.");
            }
            boolean neverConfirmed = checked == 0;
            if (neverConfirmed) {
                // Somebody typed this e-mail at sign-up and never proved it was theirs. Its owner is here now,
                // so the password that was chosen then must stop working.
                AuthService.setPassword(same, GoogleToken.randomSecret());
                same.setMustChangePassword(false);
                repos.users().updatePassword(c, same);
                confirmEmail(c, same.getId());
                wipeSessions[0] = true;
            }
            save(c, same.getId(), g, neverConfirmed);
            audit.append(c, same.getUsername(), "GOOGLE_LINKED", "Same confirmed e-mail");
            audit.append(c, same.getUsername(), "LOGIN", "Logged in with Google");
            return same;
        });
        if (wipeSessions[0]) {
            sessions.invalidateUser(user.getId());
        }
        return user;
    }

    /** Links Google to an account that logs in with a password (needs that password). */
    public void link(long userId, String credential, String password) {
        GoogleToken.Identity g = tokens.verify(credential);
        db.inTransaction(c -> {
            User u = repos.users().findById(c, userId).orElseThrow(() -> new NotFoundException("User"));
            if (u.isAdmin()) {
                throw new ValidationException("Staff accounts log in with a password.");
            }
            if (password == null || !PasswordHasher.verify(password, u.getSalt(), u.getPasswordHash())) {
                throw new ValidationException("WRONG_PASSWORD", "Your password is not correct.");
            }
            Long other = userFor(c, g.sub());
            if (other != null && other != userId) {
                throw new ValidationException("GOOGLE_TAKEN", "This Google account is linked to another Ershein account.");
            }
            save(c, userId, g, false);
            audit.append(c, u.getUsername(), "GOOGLE_LINKED", "Linked from Login security");
            notifications.notify(c, userId, "LOCK", "Google linked",
                    "You can now log in with Google. If it wasn't you, change your password and call the bank.");
            return null;
        });
    }

    /** A ready-made account: its person confirms their own e-mail with Google. Returns the confirmed e-mail. */
    public String claim(long userId, String credential) {
        GoogleToken.Identity g = tokens.verify(credential);
        db.inTransaction(c -> {
            Long other = userFor(c, g.sub());
            User same = byEmail(c, g.email());
            if ((other != null && other != userId) || (same != null && same.getId() != userId)) {
                throw new ValidationException("EMAIL_TAKEN", "An account with this email already exists.");
            }
            save(c, userId, g, false);
            return null;
        });
        return g.email();
    }

    /** True for a customer who opened the account with Google and has no password to type. */
    public boolean noPassword(long userId) {
        return db.read(c -> flag(c, userId) == 1);
    }

    /** False when every account logs in with Google, so the login page needs no password form. */
    public boolean passwordAccounts() {
        return !enabled() || db.read(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM users u LEFT JOIN google_links g ON g.user_id = u.id "
                    + "WHERE COALESCE(g.no_password, 0) = 0 LIMIT 1"); ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        });
    }

    public boolean linked(long userId) {
        return db.read(c -> linked(c, userId));
    }

    /**
     * Before a sensitive change: the password, or (with no password) a Google sign-in made just now
     * with the Google account that is linked to this one.
     */
    public void confirmOwner(long userId, String password, String credential) {
        if (credential != null && !credential.isBlank()) {
            GoogleToken.Identity g = tokens.verify(credential);
            Long owner = db.read(c -> userFor(c, g.sub()));
            if (owner == null || owner != userId) {
                throw new ValidationException("GOOGLE_OTHER", "That isn't the Google account linked to this Ershein account.");
            }
            if (System.currentTimeMillis() - g.issuedAt() > FRESH_MILLIS) {
                throw new ValidationException("GOOGLE_EXPIRED", "Google sign-in expired. Try again.");
            }
            return;
        }
        User u = db.read(c -> repos.users().findById(c, userId)).orElseThrow(() -> new NotFoundException("User"));
        if (password == null || !PasswordHasher.verify(password, u.getSalt(), u.getPasswordHash())) {
            throw new ValidationException("WRONG_PASSWORD", "Your password is not correct.");
        }
    }

    // ------------------------------------------------------------------ helpers

    private User create(Connection c, GoogleToken.Identity g) throws SQLException {
        String name = g.name() == null || g.name().isBlank() ? g.email().split("@")[0] : g.name().trim();
        User u = new User(name.substring(0, Math.min(name.length(), 80)), g.email(), null, freeUsername(c, g.email()), Role.CUSTOMER);
        AuthService.setPassword(u, GoogleToken.randomSecret()); // nobody knows it: this account logs in with Google
        u.setCreatedAt(BankClock.nowMillis());
        repos.users().insert(c, u);
        confirmEmail(c, u.getId());
        save(c, u.getId(), g, true);
        audit.append(c, u.getUsername(), "REGISTER", "New customer " + u.getFullName() + " (Google)");
        AuthService.welcome(notifications, c, u.getId());
        return u;
    }

    /** "Omar.Ahmed+x@gmail.com" -> omar.ahmed, then omar.ahmed2, omar.ahmed3 ... */
    String freeUsername(Connection c, String email) throws SQLException {
        String base = email.split("@")[0].split("\\+")[0].toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9._]", "");
        base = base.length() > 24 ? base.substring(0, 24) : base;
        try {
            StaffService.checkFree(base, false);
        } catch (ValidationException reserved) {
            base = "";
        }
        if (base.length() < 3) {
            base = "user" + base;
        }
        String name = base;
        for (int i = 2; repos.users().existsByUsername(c, name); i++) {
            name = base + i;
        }
        return name;
    }

    private static void checkOpen(User u) {
        if (u.getLockedUntil() - BankClock.nowMillis() > BANK_LOCK) {
            throw new AccountLockedException(u.getLockedUntil());
        }
    }

    private User byEmail(Connection c, String email) throws SQLException {
        String want = AuthService.canonical(email);
        try (PreparedStatement ps = c.prepareStatement("SELECT id, email FROM users"); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                if (AuthService.canonical(rs.getString(2)).equals(want)) {
                    return repos.users().findById(c, rs.getLong(1)).orElse(null);
                }
            }
        }
        return null;
    }

    private static Long userFor(Connection c, String sub) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT user_id FROM google_links WHERE sub = ?")) {
            ps.setString(1, sub);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        }
    }

    private static boolean linked(Connection c, long userId) throws SQLException {
        return flag(c, userId) >= 0;
    }

    /** -1 not linked, 0 linked and has a password, 1 linked with no password. */
    private static int flag(Connection c, long userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT no_password FROM google_links WHERE user_id = ?")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }

    /** null = an account from before e-mails were checked; 0 = never confirmed; 1 = confirmed. */
    private static Integer emailCheck(Connection c, long userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT verified FROM email_checks WHERE user_id = ?")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : null;
            }
        }
    }

    private static void confirmEmail(Connection c, long userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT OR REPLACE INTO email_checks (user_id, verified, verified_at) VALUES (?, 1, ?)")) {
            ps.setLong(1, userId);
            ps.setLong(2, BankClock.nowMillis());
            ps.executeUpdate();
        }
    }

    private static void save(Connection c, long userId, GoogleToken.Identity g, boolean noPassword) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO google_links (user_id, sub, email, no_password, linked_at) VALUES (?, ?, ?, ?, ?) "
                        + "ON CONFLICT(user_id) DO UPDATE SET sub = excluded.sub, email = excluded.email, linked_at = excluded.linked_at")) {
            ps.setLong(1, userId);
            ps.setString(2, g.sub());
            ps.setString(3, g.email());
            ps.setInt(4, noPassword ? 1 : 0);
            ps.setLong(5, BankClock.nowMillis());
            ps.executeUpdate();
        }
    }
}
