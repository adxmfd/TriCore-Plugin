package com.tricore.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Duration parsing and formatting shared across the plugin (temp-bans, {@code /seen}, {@code /playtime}).
 * {@link #parse(String)} turns tokens like {@code 2d}, {@code 12h30m}, {@code 1w} into milliseconds;
 * {@link #format(long)} is the inverse, rendering a compact {@code "3d 4h 5m"} string.
 */
public final class Durations {

    private static final Pattern TOKEN = Pattern.compile("(?i)(\\d+)\\s*([wdhms])");

    private Durations() {}

    /** Parses a duration like {@code "2d"}, {@code "12h30m"}, {@code "1w"} into millis; -1 if none/invalid. */
    public static long parse(String s) {
        if (s == null || s.isBlank()) return -1;
        Matcher m = TOKEN.matcher(s);
        long total = 0;
        boolean found = false;
        while (m.find()) {
            found = true;
            long n = Long.parseLong(m.group(1));
            switch (m.group(2).toLowerCase(Locale.ROOT)) {
                case "w" -> total += n * 7L * 24 * 3600 * 1000;
                case "d" -> total += n * 24L * 3600 * 1000;
                case "h" -> total += n * 3600L * 1000;
                case "m" -> total += n * 60L * 1000;
                case "s" -> total += n * 1000L;
            }
        }
        return found ? total : -1;
    }

    /**
     * Renders {@code millis} as a compact human string, e.g. {@code "3d 4h 5m"} or {@code "12s"}.
     * Negative inputs are clamped to zero; a zero duration renders as {@code "0s"}.
     */
    public static String format(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        long days = seconds / 86_400;
        long hours = (seconds % 86_400) / 3_600;
        long minutes = (seconds % 3_600) / 60;
        long secs = seconds % 60;

        StringBuilder sb = new StringBuilder();
        if (days > 0) sb.append(days).append("d ");
        if (hours > 0) sb.append(hours).append("h ");
        if (minutes > 0) sb.append(minutes).append("m ");
        if (secs > 0 || sb.length() == 0) sb.append(secs).append("s");
        return sb.toString().trim();
    }
}
