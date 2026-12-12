package utils;

import model.ChatMessage;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import common.ProtocolParser;

/**
 * Safe file access for chat history ({@code data/history/<username>.txt}) and
 * server logs ({@code data/logs/server-<date>.log}). Files are only ever
 * appended to, so existing history is never overwritten.
 */
public final class FileManager {

    private static final Object LOCK = new Object();
    private static volatile Path baseDir = Paths.get("data");

    private FileManager() {
    }

    /** Changes the data directory (used by tests). */
    public static void setBaseDir(Path dir) {
        baseDir = dir;
    }

    public static Path historyDir() {
        return baseDir.resolve("history");
    }

    public static Path logsDir() {
        return baseDir.resolve("logs");
    }

    /** Resolves the history file of a user, rejecting anything that could escape the directory. */
    public static Path historyFile(String username) throws IOException {
        if (ProtocolParser.validateUsername(username) != null) {
            throw new IOException("Invalid username for history file");
        }
        Path dir = historyDir().toAbsolutePath().normalize();
        Files.createDirectories(dir);
        Path file = dir.resolve(username.toLowerCase(Locale.ROOT) + ".txt").normalize();
        if (!file.startsWith(dir)) {
            throw new IOException("Unsafe history path");
        }
        return file;
    }

    public static void appendHistory(String username, ChatMessage message) throws IOException {
        Path file = historyFile(username);
        String line = message.toHistoryLine() + System.lineSeparator();
        synchronized (LOCK) {
            Files.writeString(file, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    /** Loads at most the last {@code maxMessages} valid messages; invalid lines are skipped. */
    public static List<ChatMessage> loadHistory(String username, int maxMessages) throws IOException {
        Path file = historyFile(username);
        List<ChatMessage> result = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return result;
        }
        synchronized (LOCK) {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    ChatMessage m = ChatMessage.fromHistoryLine(line);
                    if (m != null) {
                        result.add(m);
                    }
                }
            }
        }
        int from = Math.max(0, result.size() - maxMessages);
        return new ArrayList<>(result.subList(from, result.size()));
    }

    public static void appendLog(String line) throws IOException {
        Path dir = logsDir();
        Files.createDirectories(dir);
        Path file = dir.resolve("server-" + DateTimeUtils.formatDate(System.currentTimeMillis()) + ".log");
        synchronized (LOCK) {
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }
}
