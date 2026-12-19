package com.tricore.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal {@code .env} reader for secrets that must not live in config.yml — namely the Discord bot
 * token. Supports {@code KEY=value} lines, {@code #} comments, blank lines, {@code export KEY=...}
 * prefixes, and optional single/double quotes around the value. No interpolation, no dependencies.
 */
public final class DotEnv {

    private DotEnv() {}

    /** Parses {@code file} into a key→value map. Returns an empty map if it does not exist or is unreadable. */
    public static Map<String, String> parse(Path file) {
        Map<String, String> out = new HashMap<>();
        if (file == null || !Files.isRegularFile(file)) return out;
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return out;
        }
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("export ")) line = line.substring("export ".length()).strip();
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).strip();
            String value = line.substring(eq + 1).strip();
            if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')
                    && value.charAt(value.length() - 1) == value.charAt(0)) {
                value = value.substring(1, value.length() - 1);
            }
            out.put(key, value);
        }
        return out;
    }

    /** @return the value for {@code key} in {@code file}, or {@code null} if absent/blank. */
    public static String get(Path file, String key) {
        String v = parse(file).get(key);
        return (v == null || v.isBlank()) ? null : v;
    }
}
