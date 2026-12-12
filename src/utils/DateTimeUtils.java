package utils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Time formatting helpers (java.time only). */
public final class DateTimeUtils {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private DateTimeUtils() {
    }

    private static LocalDateTime local(long epochMillis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault());
    }

    /** "10:30 PM" */
    public static String formatTime(long epochMillis) {
        return TIME.format(local(epochMillis));
    }

    /** "2026-12-09 22:30:05" */
    public static String formatStamp(long epochMillis) {
        return STAMP.format(local(epochMillis));
    }

    /** "2026-12-09" */
    public static String formatDate(long epochMillis) {
        return DATE.format(local(epochMillis));
    }

    /** Parses the output of {@link #formatStamp(long)}. */
    public static long parseStamp(String stamp) {
        return LocalDateTime.parse(stamp, STAMP).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    /** "HH:MM:SS" (hours may exceed 24). */
    public static String formatUptime(long millis) {
        long total = Math.max(0, millis) / 1000;
        return String.format("%02d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60);
    }
}
