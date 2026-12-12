package model;

import utils.DateTimeUtils;

import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A message as shown in the chat window and stored in the history files.
 *
 * <p>History line format (human readable, one message per line):
 * <pre>
 * [2026-12-09 22:30:05] [CHAT] Manas: Hello everyone!
 * [2026-12-09 22:31:10] [PRIVATE] Rahul -> Manas: Are you there?
 * [2026-12-09 22:32:00] [SYSTEM] Rahul joined the chat.
 * </pre>
 */
public record ChatMessage(Kind kind, long timestamp, String sender, String recipient, String text) {

    public enum Kind { CHAT, PRIVATE, SYSTEM }

    private static final Pattern LINE = Pattern.compile(
            "^\\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})] \\[(CHAT|PRIVATE|SYSTEM)] (.*)$");
    private static final Pattern CHAT_BODY = Pattern.compile("^(\\w{3,16}): (.*)$");
    private static final Pattern PRIVATE_BODY = Pattern.compile("^(\\w{3,16}) -> (\\w{3,16}): (.*)$");

    public static ChatMessage chat(String sender, String text, long timestamp) {
        return new ChatMessage(Kind.CHAT, timestamp, sender, "", text);
    }

    public static ChatMessage privateMessage(String sender, String recipient, String text, long timestamp) {
        return new ChatMessage(Kind.PRIVATE, timestamp, sender, recipient, text);
    }

    public static ChatMessage system(String text) {
        return new ChatMessage(Kind.SYSTEM, System.currentTimeMillis(), "", "", text);
    }

    public String toHistoryLine() {
        String stamp = "[" + DateTimeUtils.formatStamp(timestamp) + "] [" + kind + "] ";
        return switch (kind) {
            case CHAT -> stamp + sender + ": " + text;
            case PRIVATE -> stamp + sender + " -> " + recipient + ": " + text;
            case SYSTEM -> stamp + text;
        };
    }

    /** Parses a history line; returns {@code null} if the line is not valid. */
    public static ChatMessage fromHistoryLine(String line) {
        if (line == null) {
            return null;
        }
        Matcher m = LINE.matcher(line);
        if (!m.matches()) {
            return null;
        }
        long ts;
        try {
            ts = DateTimeUtils.parseStamp(m.group(1));
        } catch (DateTimeParseException e) {
            return null;
        }
        String body = m.group(3);
        switch (m.group(2)) {
            case "CHAT" -> {
                Matcher c = CHAT_BODY.matcher(body);
                return c.matches() ? chat(c.group(1), c.group(2), ts) : null;
            }
            case "PRIVATE" -> {
                Matcher p = PRIVATE_BODY.matcher(body);
                return p.matches() ? privateMessage(p.group(1), p.group(2), p.group(3), ts) : null;
            }
            default -> {
                return new ChatMessage(Kind.SYSTEM, ts, "", "", body);
            }
        }
    }
}
