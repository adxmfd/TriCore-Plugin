package com.tricore.storage;

import java.util.UUID;

/**
 * A registered authentication account. Mutable so the session ({@code lastIp}/{@code lastLogin}) and
 * {@code autoLogin} fields can be refreshed without recreating the object.
 */
public final class Account {

    private final UUID uuid;
    private String name;
    private String passwordHash;
    private String discordId;   // linked Discord user snowflake, or null (e.g. Floodgate / forced accounts)
    private boolean autoLogin;  // true = authenticate on join without Discord (admin /authadmin forceregister)
    private final String registrationIp;
    private String lastIp;
    private long lastLogin; // epoch millis, 0 = never

    public Account(UUID uuid, String name, String passwordHash, String discordId, boolean autoLogin,
                   String registrationIp, String lastIp, long lastLogin) {
        this.uuid = uuid;
        this.name = name;
        this.passwordHash = passwordHash;
        this.discordId = discordId;
        this.autoLogin = autoLogin;
        this.registrationIp = registrationIp;
        this.lastIp = lastIp;
        this.lastLogin = lastLogin;
    }

    public UUID uuid() { return uuid; }

    public String name() { return name; }
    public void name(String name) { this.name = name; }

    public String passwordHash() { return passwordHash; }
    public void passwordHash(String passwordHash) { this.passwordHash = passwordHash; }

    public String discordId() { return discordId; }
    public void discordId(String discordId) { this.discordId = discordId; }

    public boolean autoLogin() { return autoLogin; }
    public void autoLogin(boolean autoLogin) { this.autoLogin = autoLogin; }

    public String registrationIp() { return registrationIp; }

    public String lastIp() { return lastIp; }
    public void lastIp(String lastIp) { this.lastIp = lastIp; }

    public long lastLogin() { return lastLogin; }
    public void lastLogin(long lastLogin) { this.lastLogin = lastLogin; }
}
