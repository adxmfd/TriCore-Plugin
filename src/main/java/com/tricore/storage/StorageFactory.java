package com.tricore.storage;

import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

/** Builds the {@link Storage} backend selected by {@code storage.type} (sqlite | mysql). */
public final class StorageFactory {

    private StorageFactory() {}

    public static Storage create(JavaPlugin plugin) {
        String type = plugin.getConfig().getString("storage.type", "sqlite").toLowerCase(Locale.ROOT);
        if (type.equals("mysql") || type.equals("mariadb")) {
            var c = plugin.getConfig();
            plugin.getLogger().info("Storage backend: MySQL/MariaDB");
            return new MySqlStorage(plugin.getLogger(),
                    c.getString("storage.mysql.host", "localhost"),
                    c.getInt("storage.mysql.port", 3306),
                    c.getString("storage.mysql.database", "tricore"),
                    c.getString("storage.mysql.username", "root"),
                    c.getString("storage.mysql.password", ""));
        }
        return new SqliteStorage(plugin.getDataFolder(), plugin.getLogger());
    }

    /**
     * Builds a MySQL/MariaDB backend from the {@code storage.mysql.*} config, regardless of the active
     * {@code storage.type}. Used by {@code /tricore migrate mysql} to open the copy target while the plugin
     * keeps running on SQLite.
     */
    public static MySqlStorage createMySql(JavaPlugin plugin) {
        var c = plugin.getConfig();
        return new MySqlStorage(plugin.getLogger(),
                c.getString("storage.mysql.host", "localhost"),
                c.getInt("storage.mysql.port", 3306),
                c.getString("storage.mysql.database", "tricore"),
                c.getString("storage.mysql.username", "root"),
                c.getString("storage.mysql.password", ""));
    }
}
