package com.ershein.security;

import com.ershein.model.Role;

/** A logged-in user's session. Kept in memory on the server; the client only holds the random token. */
public final class Session {

    private final String token;
    private final long userId;
    private volatile String username;
    private volatile boolean adminMode;
    private final Role role;
    private volatile long lastSeen;

    public Session(String token, long userId, String username, Role role, long now) {
        this.token = token;
        this.userId = userId;
        this.username = username;
        this.role = role;
        this.lastSeen = now;
    }

    public void touch(long now) {
        lastSeen = now;
    }

    /** Uses the officer console now: a staff account, or a team member who switched to it. */
    public boolean isAdmin() {
        return staffRole() || adminMode;
    }

    public boolean staffRole() {
        return role == Role.ADMIN;
    }

    public boolean adminMode() { return adminMode; }
    public void adminMode(boolean on) { adminMode = on; }
    void rename(String newName) { username = newName; }

    public String token() { return token; }
    public long userId() { return userId; }
    public String username() { return username; }
    public Role role() { return role; }
    public long lastSeen() { return lastSeen; }
}
