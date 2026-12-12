package common;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Encodes and decodes protocol messages. This class has no dependency on
 * networking or GUI code.
 *
 * <p>Framing: one message per line. Fields are separated by {@code '|'}.
 * Inside a field the characters {@code \ | LF CR} are escaped as
 * {@code \\ \p \n \r}, so user text can contain any character (spaces,
 * punctuation, pipes, backslashes, Unicode) without breaking the framing.
 */
public final class ProtocolParser {

    public static final int PROTOCOL_VERSION = 1;
    public static final int MAX_MESSAGE_LENGTH = 2000;
    public static final int MIN_USERNAME_LENGTH = 3;
    public static final int MAX_USERNAME_LENGTH = 16;
    /** Hard limit for one raw protocol line; protects against memory exhaustion. */
    public static final int MAX_LINE_LENGTH = 8192;
    private static final int MAX_FIELDS = 256;
    private static final char DELIMITER = '|';
    private static final Pattern USERNAME_PATTERN = Pattern.compile("[A-Za-z0-9_]+");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}\\u2028\\u2029]+");

    private ProtocolParser() {
    }

    /** Serialises a message to a single line (without the trailing newline). */
    public static String encode(Message message) {
        StringBuilder sb = new StringBuilder(message.type().name());
        for (String field : message.fields()) {
            sb.append(DELIMITER).append(escape(field));
        }
        return sb.toString();
    }

    /** Parses one line (without newline). Never returns null. */
    public static Message decode(String line) throws ProtocolException {
        if (line == null || line.isEmpty()) {
            throw new ProtocolException("Empty message");
        }
        if (line.length() > MAX_LINE_LENGTH) {
            throw new ProtocolException("Message too long");
        }
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= line.length(); i++) {
            if (i == line.length() || line.charAt(i) == DELIMITER) {
                parts.add(line.substring(start, i));
                start = i + 1;
                if (parts.size() > MAX_FIELDS) {
                    throw new ProtocolException("Too many fields");
                }
            }
        }
        MessageType type = MessageType.fromName(parts.get(0));
        if (type == null) {
            throw new ProtocolException("Unknown message type");
        }
        List<String> fields = new ArrayList<>(parts.size() - 1);
        for (int i = 1; i < parts.size(); i++) {
            fields.add(unescape(parts.get(i)));
        }
        return new Message(type, fields);
    }

    public static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '|' -> sb.append("\\p");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String unescape(String s) throws ProtocolException {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (++i >= s.length()) {
                throw new ProtocolException("Dangling escape character");
            }
            char n = s.charAt(i);
            char decoded = switch (n) {
                case '\\' -> '\\';
                case 'p' -> '|';
                case 'n' -> '\n';
                case 'r' -> '\r';
                default -> throw new ProtocolException("Invalid escape sequence");
            };
            sb.append(decoded);
        }
        return sb.toString();
    }

    /**
     * Reads one line terminated by LF or CRLF, refusing lines longer than
     * {@link #MAX_LINE_LENGTH}. Returns {@code null} at end of stream.
     */
    public static String readLine(BufferedReader reader) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = reader.read()) != -1) {
            if (c == '\n') {
                int len = sb.length();
                if (len > 0 && sb.charAt(len - 1) == '\r') {
                    sb.setLength(len - 1);
                }
                return sb.toString();
            }
            if (sb.length() >= MAX_LINE_LENGTH) {
                throw new IOException("Incoming line exceeds " + MAX_LINE_LENGTH + " characters");
            }
            sb.append((char) c);
        }
        return null;
    }

    /** Returns an error description, or {@code null} if the username is acceptable. */
    public static String validateUsername(String name) {
        if (name == null || name.isBlank()) {
            return "Username cannot be empty.";
        }
        if (name.length() < MIN_USERNAME_LENGTH || name.length() > MAX_USERNAME_LENGTH) {
            return "Username must be " + MIN_USERNAME_LENGTH + "-" + MAX_USERNAME_LENGTH + " characters long.";
        }
        if (!USERNAME_PATTERN.matcher(name).matches()) {
            return "Username may only contain letters, numbers and underscores.";
        }
        return null;
    }

    /** Replaces control characters (tabs, line breaks, ...) by spaces and trims. */
    public static String sanitizeText(String text) {
        if (text == null) {
            return "";
        }
        return CONTROL_CHARS.matcher(text).replaceAll(" ").trim();
    }
}
