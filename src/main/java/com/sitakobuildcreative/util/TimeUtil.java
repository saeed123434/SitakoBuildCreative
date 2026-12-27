package com.sitakobuildcreative.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses and formats grant durations like "30m", "12h", "7d", "2w", or "permanent".
 */
public final class TimeUtil {

    private static final Pattern DURATION_PART = Pattern.compile("(\\d+)([smhdw])");

    private TimeUtil() {
    }

    /**
     * Parses a duration string into milliseconds.
     *
     * @return 0 for permanent ("perm", "permanent", "forever", "0"), >0 for finite duration, or -1 if invalid.
     */
    public static long parseDurationMillis(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0L;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.equals("perm") || s.equals("permanent") || s.equals("forever") || s.equals("0")) {
            return 0L;
        }
        Matcher m = DURATION_PART.matcher(s);
        long totalMs = 0L;
        int matchedLen = 0;
        while (m.find()) {
            matchedLen += m.group(0).length();
            long val = Long.parseLong(m.group(1));
            char unit = m.group(2).charAt(0);
            totalMs += switch (unit) {
                case 's' -> val * 1_000L;
                case 'm' -> val * 60_000L;
                case 'h' -> val * 3_600_000L;
                case 'd' -> val * 86_400_000L;
                case 'w' -> val * 604_800_000L;
                default -> 0L;
            };
        }
        if (matchedLen != s.length() || totalMs <= 0L) {
            return -1L;
        }
        return totalMs;
    }

    public static String formatRemaining(long expiresAtMs) {
        if (expiresAtMs <= 0L) {
            return "Permanent";
        }
        long diff = expiresAtMs - System.currentTimeMillis();
        if (diff <= 0L) {
            return "Expired";
        }
        long secs = diff / 1000L;
        long days = secs / 86400L;
        long hours = (secs % 86400L) / 3600L;
        long mins = (secs % 3600L) / 60L;
        long remSecs = secs % 60L;
        StringBuilder sb = new StringBuilder();
        if (days > 0) sb.append(days).append("d ");
        if (hours > 0) sb.append(hours).append("h ");
        if (mins > 0) sb.append(mins).append("m ");
        if (sb.length() == 0) sb.append(remSecs).append("s");
        return sb.toString().trim();
    }
}
