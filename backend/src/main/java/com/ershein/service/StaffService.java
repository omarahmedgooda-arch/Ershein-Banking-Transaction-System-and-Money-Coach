package com.ershein.service;

import com.ershein.db.Database;
import com.ershein.exception.ForbiddenException;
import com.ershein.exception.ValidationException;
import com.ershein.model.User;
import com.ershein.security.Session;
import com.ershein.util.Env;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The team: customers like everybody else, who can also open the officer console with the same login.
 * ERSHEIN_STAFF_EMAILS holds their Google addresses (private, only on the server). What counts is the address Google
 * confirmed when they logged in, so typing a teammate's address somewhere in the app gives nobody any power.
 */
public class StaffService {

    private final Database db;
    private final AuditService audit;
    private final Set<String> emails = new TreeSet<>();

    public StaffService(Database db, AuditService audit, String list) {
        this.db = db;
        this.audit = audit;
        for (String e : (list == null ? "" : list).split("[,;\\s]+")) {
            if (e.contains("@")) {
                emails.add(AuthService.canonical(e));
            }
        }
    }

    public static String fromEnv() {
        return Env.get("ERSHEIN_STAFF_EMAILS");
    }

    public boolean enabled() {
        return !emails.isEmpty();
    }

    public boolean isStaff(long userId) {
        return enabled() && db.read(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT email FROM google_links WHERE user_id = ?")) {
                ps.setLong(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() && emails.contains(AuthService.canonical(rs.getString(1)));
                }
            }
        });
    }

    /** Moves this login between the customer app and the officer console. */
    public void switchTo(Session s, boolean admin) {
        if (!isStaff(s.userId())) {
            throw new ForbiddenException();
        }
        if (admin != s.adminMode()) {
            db.inTransaction(c -> {
                audit.append(c, s.username(), admin ? "STAFF_MODE_ON" : "STAFF_MODE_OFF", admin ? "Opened the officer console" : "Back to the customer app");
                return null;
            });
            s.adminMode(admin);
        }
    }

    /** Officer console access: a staff account, or a team member who switched to it and is still on the list. */
    public boolean mayUseConsole(Session s) {
        return s.staffRole() || (s.adminMode() && isStaff(s.userId()));
    }

    /** User ids of the team, for alerts on Telegram. */
    public List<Long> ids(Connection c) throws SQLException {
        List<Long> out = new ArrayList<>();
        if (enabled()) {
            try (PreparedStatement ps = c.prepareStatement("SELECT user_id, email FROM google_links"); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (emails.contains(AuthService.canonical(rs.getString(2)))) {
                        out.add(rs.getLong(1));
                    }
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ usernames

    /** Names that would make a customer look like the bank. */
    private static final java.util.regex.Pattern RESERVED = java.util.regex.Pattern.compile(
            "^(admin|administrator|ershein|ershak|bank|support|help|officer|staff|teller|security|system|root|moderator|status404).*");

    static void checkFree(String username, boolean staff) {
        if (!staff && RESERVED.matcher(username.replaceAll("[._]", "")).matches()) {
            throw new ValidationException("USERNAME_TAKEN", "That username is already taken. Try another.");
        }
    }

    /** The customer picks their own username (people send them money with it). */
    public User rename(Repositories repos, long userId, String username) {
        String clean = com.ershein.util.Validators.username(username);
        boolean staff = isStaff(userId);
        return db.inTransaction(c -> {
            User u = repos.users().findById(c, userId).orElseThrow(() -> new com.ershein.exception.NotFoundException("User"));
            if (clean.equals(u.getUsername())) {
                return u;
            }
            checkFree(clean, staff);
            if (repos.users().existsByUsername(c, clean)) {
                throw new ValidationException("USERNAME_TAKEN", "That username is already taken. Try another.");
            }
            String old = u.getUsername();
            repos.users().updateUsername(c, userId, clean);
            repos.users().updatePhone(c, userId, u.getPhone()); // an empty phone is stored under the username
            audit.append(c, clean, "USERNAME_CHANGED", old + " -> " + clean);
            return repos.users().findById(c, userId).orElseThrow();
        });
    }
}
